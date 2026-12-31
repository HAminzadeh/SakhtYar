package com.sakhtyar.ukg.auto;

import javax.sql.DataSource;
import java.sql.*;
import java.util.*;
import static com.sakhtyar.ukg.auto.DraftGraph.*;

/** Fixed, parameterized catalog reads; no business rows, function body or SQL expressions. */
public final class PostgresCatalog {
    private final DataSource source;
    private final String schema;
    private final int timeout;
    private final int maxRows;
    public PostgresCatalog(DataSource source,String schema,int timeout,int maxRows){
        this.source=Objects.requireNonNull(source);
        if(!schema.matches("[A-Za-z_][A-Za-z0-9_]{0,62}")||schema.startsWith("pg_")||schema.equals("information_schema")||timeout<1||timeout>60||maxRows<1||maxRows>100000)throw new IllegalArgumentException("COLLECTOR_CONFIG");
        this.schema=schema;this.timeout=timeout;this.maxRows=maxRows;
    }
    record Query(String kind,int keys,String sql){}
    static final List<Query> QUERIES=List.of(
        new Query("TABLE",2,"SELECT n.nspname,c.relname,c.relkind::text,c.relpersistence::text FROM pg_catalog.pg_class c JOIN pg_catalog.pg_namespace n ON n.oid=c.relnamespace WHERE n.nspname=? AND c.relkind IN ('r','p','v','m','f')"),
        new Query("COLUMN",3,"SELECT n.nspname,c.relname,a.attname,pg_catalog.format_type(a.atttypid,a.atttypmod),a.attnotnull::text,a.atthasdef::text,a.attidentity::text,a.attgenerated::text FROM pg_catalog.pg_attribute a JOIN pg_catalog.pg_class c ON c.oid=a.attrelid JOIN pg_catalog.pg_namespace n ON n.oid=c.relnamespace WHERE n.nspname=? AND c.relkind IN ('r','p','v','m','f') AND a.attnum>0 AND NOT a.attisdropped"),
        new Query("CONSTRAINT",3,"SELECT n.nspname,c.relname,k.conname,k.contype::text,COALESCE((SELECT json_agg(a.attname ORDER BY u.ord)::text FROM unnest(k.conkey) WITH ORDINALITY u(num,ord) JOIN pg_catalog.pg_attribute a ON a.attrelid=c.oid AND a.attnum=u.num),''),COALESCE(nt.nspname,''),COALESCE(t.relname,''),COALESCE((SELECT json_agg(a.attname ORDER BY u.ord)::text FROM unnest(k.confkey) WITH ORDINALITY u(num,ord) JOIN pg_catalog.pg_attribute a ON a.attrelid=t.oid AND a.attnum=u.num),''),k.confupdtype::text,k.confdeltype::text,k.convalidated::text,k.condeferrable::text,k.condeferred::text FROM pg_catalog.pg_constraint k JOIN pg_catalog.pg_class c ON c.oid=k.conrelid JOIN pg_catalog.pg_namespace n ON n.oid=c.relnamespace LEFT JOIN pg_catalog.pg_class t ON t.oid=k.confrelid LEFT JOIN pg_catalog.pg_namespace nt ON nt.oid=t.relnamespace WHERE n.nspname=?"),
        new Query("INDEX",3,"SELECT n.nspname,c.relname,i.relname,am.amname,x.indisunique::text,x.indisprimary::text,x.indisvalid::text,x.indnkeyatts::text,COALESCE((SELECT json_agg(COALESCE(a.attname,'<expression>') ORDER BY u.ord)::text FROM unnest(x.indkey::smallint[]) WITH ORDINALITY u(num,ord) LEFT JOIN pg_catalog.pg_attribute a ON a.attrelid=c.oid AND a.attnum=u.num),''),(x.indpred IS NOT NULL)::text,(x.indexprs IS NOT NULL)::text FROM pg_catalog.pg_index x JOIN pg_catalog.pg_class c ON c.oid=x.indrelid JOIN pg_catalog.pg_class i ON i.oid=x.indexrelid JOIN pg_catalog.pg_namespace n ON n.oid=c.relnamespace JOIN pg_catalog.pg_am am ON am.oid=i.relam WHERE n.nspname=?"),
        new Query("FUNCTION",3,"SELECT n.nspname,p.proname,pg_catalog.oidvectortypes(p.proargtypes),pg_catalog.format_type(p.prorettype,NULL),p.prokind::text,p.provolatile::text,p.prosecdef::text FROM pg_catalog.pg_proc p JOIN pg_catalog.pg_namespace n ON n.oid=p.pronamespace WHERE n.nspname=?"),
        new Query("TRIGGER",3,"SELECT n.nspname,c.relname,t.tgname,t.tgtype::text,t.tgenabled::text,pn.nspname,p.proname,pg_catalog.oidvectortypes(p.proargtypes) FROM pg_catalog.pg_trigger t JOIN pg_catalog.pg_class c ON c.oid=t.tgrelid JOIN pg_catalog.pg_namespace n ON n.oid=c.relnamespace JOIN pg_catalog.pg_proc p ON p.oid=t.tgfoid JOIN pg_catalog.pg_namespace pn ON pn.oid=p.pronamespace WHERE n.nspname=? AND NOT t.tgisinternal")
    );
    public record Result(Map<String,Fact> facts,Map<String,Edge> edges,Map<String,String> nameAliases){}
    static String id(String kind,String... keys){var a=new ArrayList<String>();a.add("PG:"+kind);a.addAll(List.of(keys));return digest(a.toArray(String[]::new));}
    static void edge(Map<String,Edge> edges,String a,String b,String kind){var e=new Edge(a,b,kind,"CATALOG_OBSERVED");edges.put(e.id(),e);}
    public Result collect() throws SQLException {
        var facts=new HashMap<String,Fact>();var edges=new HashMap<String,Edge>();var links=new ArrayList<String[]>();var aliases=new HashMap<String,String>();
        int count=0;
        try(Connection c=source.getConnection()){
            // A pooled connection must be returned in its original state, even on failure.
            boolean auto=c.getAutoCommit(),ro=c.isReadOnly();int isolation=c.getTransactionIsolation();
            if(!auto)throw new SQLException("UNEXPECTED_POOL_TRANSACTION");
            boolean started=false;
            try{
                c.setReadOnly(true);c.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);c.setAutoCommit(false);started=true;
                try(Statement st=c.createStatement()){
                    st.setQueryTimeout(timeout);
                    st.execute("SET TRANSACTION ISOLATION LEVEL REPEATABLE READ READ ONLY");
                    try(ResultSet rs=st.executeQuery("SHOW transaction_read_only")){if(!rs.next()||!"on".equals(rs.getString(1)))throw new SQLException("NOT_READ_ONLY");}
                    try(ResultSet rs=st.executeQuery("SHOW transaction_isolation")){if(!rs.next()||!"repeatable read".equals(rs.getString(1)))throw new SQLException("NOT_REPEATABLE_READ");}
                    st.execute("SET LOCAL statement_timeout = "+(timeout*1000));
                }
                try(PreparedStatement p=c.prepareStatement("SELECT pg_catalog.has_schema_privilege(oid,'USAGE') FROM pg_catalog.pg_namespace WHERE nspname=?")){
                    p.setQueryTimeout(timeout);p.setString(1,schema);try(ResultSet rs=p.executeQuery()){if(!rs.next()||!rs.getBoolean(1))throw new SQLException("SCHEMA_NOT_VISIBLE");}
                }
                for(Query q:QUERIES){
                    if(Thread.currentThread().isInterrupted())throw new SQLException("CANCELLED");
                    try(PreparedStatement p=c.prepareStatement(q.sql)){
                        p.setString(1,schema);p.setQueryTimeout(timeout);p.setFetchSize(256);p.setMaxRows(maxRows+1);
                        try(ResultSet rs=p.executeQuery()){
                            int n=rs.getMetaData().getColumnCount();
                            while(rs.next()){
                                if(++count>maxRows||Thread.currentThread().isInterrupted())throw new SQLException("CATALOG_LIMIT_OR_CANCELLED");
                                String[] v=new String[n];for(int i=0;i<n;i++){v[i]=rs.getString(i+1);if(v[i]==null)v[i]="<null>";if(v[i].length()>4096)throw new SQLException("CATALOG_VALUE_LIMIT");}
                                String key=id(q.kind,Arrays.copyOf(v,q.keys));
                                if(facts.putIfAbsent(key,new Fact(key,"PG_"+q.kind,digest(v),VERSION,"CATALOG_OBSERVED"))!=null)throw new SQLException("DUPLICATE_CATALOG_ID");
                                if(q.kind.equals("TABLE")||q.kind.equals("COLUMN")){
                                    String name=q.kind.equals("TABLE")?v[1]:v[1]+"."+v[2];
                                    for(String alias:List.of(name,v[0]+"."+name)){String aliasId=digest("EXPECTED_"+q.kind,byteHash(alias.getBytes(java.nio.charset.StandardCharsets.UTF_8)));if(aliases.putIfAbsent(aliasId,key)!=null&&!aliases.get(aliasId).equals(key))throw new SQLException("CATALOG_ALIAS_AMBIGUITY");}
                                }
                                if(Set.of("COLUMN","CONSTRAINT","INDEX","TRIGGER").contains(q.kind))links.add(new String[]{key,id("TABLE",v[0],v[1]),"PG_BELONGS_TO"});
                                if(q.kind.equals("CONSTRAINT")&&v[3].equals("f")&&v[5].equals(schema))links.add(new String[]{key,id("TABLE",v[5],v[6]),"PG_FK_REFERENCES"});
                                if(q.kind.equals("TRIGGER")&&v[5].equals(schema))links.add(new String[]{key,id("FUNCTION",v[5],v[6],v[7]),"PG_TRIGGER_FUNCTION"});
                            }
                        }
                    }
                }
                if(facts.values().stream().noneMatch(f->f.kind().equals("PG_TABLE")))throw new SQLException("EMPTY_CATALOG");
                // Flyway metadata only; fixed public history table, no scripts, users or descriptions.
                if(schema.equals("public")){
                    try(Statement st=c.createStatement()){
                        st.setQueryTimeout(timeout);st.setMaxRows(maxRows+1);
                        try(ResultSet rs=st.executeQuery("SELECT version,checksum,success FROM public.flyway_schema_history WHERE version IS NOT NULL")){
                            while(rs.next()){
                                if(++count>maxRows)throw new SQLException("CATALOG_LIMIT");
                                String version=rs.getString(1);if(version==null||!version.matches("[0-9._-]{1,128}"))throw new SQLException("FLYWAY_VERSION");
                                String k=id("MIGRATION",schema,version);aliases.put(digest("EXPECTED_MIGRATION",byteHash(version.getBytes(java.nio.charset.StandardCharsets.UTF_8))),k);
                                if(!rs.getBoolean(3))throw new SQLException("FLYWAY_FAILED_HISTORY");
                                if(facts.putIfAbsent(k,new Fact(k,"PG_MIGRATION",digest(version,Objects.toString(rs.getObject(2),"<null>"),"success"),VERSION,"CATALOG_OBSERVED"))!=null)throw new SQLException("DUPLICATE_MIGRATION");
                            }
                        }
                    }
                }else throw new SQLException("FLYWAY_SCOPE_UNVERIFIED");
                if(facts.values().stream().noneMatch(f->f.kind().equals("PG_MIGRATION")))throw new SQLException("FLYWAY_HISTORY_EMPTY");
                for(String[] link:links){
                    if(!facts.containsKey(link[1]))throw new SQLException("CATALOG_RELATION_INCOMPLETE");
                    edge(edges,link[0],link[1],link[2]);
                }
            }finally{
                // Never re-enable autocommit until rollback has succeeded.
                if(started){
                    try{c.rollback();}catch(SQLException e){try{c.abort(Runnable::run);}catch(SQLException ignored){}throw e;}
                }
                try{c.setAutoCommit(auto);c.setTransactionIsolation(isolation);c.setReadOnly(ro);}
                catch(SQLException e){try{c.abort(Runnable::run);}catch(SQLException ignored){}throw e;}
            }
        }
        return new Result(Map.copyOf(facts),Map.copyOf(edges),Map.copyOf(aliases));
    }
}
