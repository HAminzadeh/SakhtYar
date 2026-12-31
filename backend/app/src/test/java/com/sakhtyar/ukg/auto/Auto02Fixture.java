package com.sakhtyar.ukg.auto;

import java.io.*;
import java.lang.reflect.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.sql.*;
import java.time.Duration;
import java.util.*;
import javax.sql.DataSource;
import static com.sakhtyar.ukg.auto.DraftGraph.*;

public final class Auto02Fixture {
    static void check(boolean c,String message){if(!c)throw new AssertionError(message);}
    static final String REV="a".repeat(40);
    public static void main(String[] args)throws Exception{
        graph();manifest();catalog();coordinator();watcher();
        System.out.println("AUTO02_JDK_FIXTURES=PASS (5 groups)");
    }
    static void graph(){
        String a=digest("a"),b=digest("b");var fa=new Fact(a,"A",digest("1"),VERSION,"CANDIDATE");var fb=new Fact(b,"B",digest("2"),VERSION,"CANDIDATE");
        var edge=new Edge(a,b,"USES","CANDIDATE");var back=new Edge(b,a,"USES","CANDIDATE");
        var x=Snapshot.of(REV,Map.of(a,fa,b,fb),Map.of(edge.id(),edge,back.id(),back));
        var y=Snapshot.of(REV,Map.of(b,fb,a,fa),Map.of(back.id(),back,edge.id(),edge));
        check(x.fingerprint().equals(y.fingerprint()),"order-independent");
        var changed=new Fact(a,"A",digest("3"),VERSION,"CANDIDATE");var z=Snapshot.of(REV,Map.of(a,changed,b,fb),Map.of(edge.id(),edge));
        var delta=diff(x,z);check(delta.modified().equals(Set.of(a))&&delta.edgesRemoved().contains(back.id()),"delta");
        check(apply(x,z,delta).fingerprint().equals(z.fingerprint()),"equivalence");
        check(impact(x,Set.of(b),4,10).size()==2,"cycle-safe impact");
        try{Snapshot.of(REV,Map.of(a,fa),Map.of(edge.id(),edge));throw new AssertionError("dangling");}catch(IllegalArgumentException expected){}
    }
    static void manifest()throws Exception{
        String a=digest("a"),b=digest("b"),bid=digest("build"),source=digest("src");
        var rows=new ArrayList<>(List.of("F\t"+a+"\tA\t"+digest("1")+"\t"+VERSION+"\tCANDIDATE","F\t"+b+"\tB\t"+digest("2")+"\t"+VERSION+"\tCANDIDATE","E\t"+a+"\t"+b+"\tREL\tCANDIDATE"));Collections.sort(rows);
        byte[] raw=(BuildManifest.SCHEMA+"\t"+REV+"\t"+bid+"\t"+source+"\tCOMPLETE_DRAFT\n"+String.join("\n",rows)+"\n").getBytes(StandardCharsets.US_ASCII);
        check(BuildManifest.read(new ByteArrayInputStream(raw),REV,bid,byteHash(raw)).snapshot().facts().size()==2,"manifest");
        try{BuildManifest.read(new ByteArrayInputStream(raw),REV,bid,digest("wrong"));throw new AssertionError("tamper");}catch(IOException expected){}
        try{BuildManifest.read(new ByteArrayInputStream(raw),"b".repeat(40),bid,byteHash(raw));throw new AssertionError("revision");}catch(IOException expected){}
    }
    @SuppressWarnings("unchecked") static <T>T proxy(Class<T> type,InvocationHandler handler){return (T)Proxy.newProxyInstance(type.getClassLoader(),new Class<?>[]{type},handler);}
    static final class Fake {
        boolean ro=false,auto=true,rollback=false,closed=false,denyReadOnly=false,added=false;int isolation=Connection.TRANSACTION_READ_COMMITTED,queries=0;
        DataSource ds(){return proxy(DataSource.class,(o,m,a)->{if(m.getName().equals("getConnection"))return connection();throw new UnsupportedOperationException(m.getName());});}
        Connection connection(){return proxy(Connection.class,(o,m,a)->switch(m.getName()){
            case "getAutoCommit"->auto;case "isReadOnly"->ro;case "getTransactionIsolation"->isolation;
            case "setReadOnly"->{ro=(boolean)a[0];yield null;}
            case "setTransactionIsolation"->{isolation=(int)a[0];yield null;}
            case "setAutoCommit"->{if((boolean)a[0]&&!auto)check(rollback,"rollback before restoring");auto=(boolean)a[0];yield null;}
            case "rollback"->{rollback=true;yield null;}
            case "close"->{closed=true;yield null;}
            case "createStatement"->statement(Statement.class,null);
            case "prepareStatement"->statement(PreparedStatement.class,(String)a[0]);
            default->throw new UnsupportedOperationException(m.getName());
        });}
        <T> T statement(Class<T> type,String sql){return proxy(type,(o,m,a)->switch(m.getName()){
            case "setQueryTimeout","setString","setFetchSize","setMaxRows","close"->null;
            case "execute"->{check(ro&&!auto&&isolation==Connection.TRANSACTION_REPEATABLE_READ,"read-only handshake");String q=(String)a[0];check(q.startsWith("SET TRANSACTION")||q.startsWith("SET LOCAL statement_timeout"),"fixed setup");yield true;}
            case "executeQuery"->{String q=sql==null?(String)a[0]:sql;check(ro&&!auto,"query transaction");queries++;yield result(q);}
            default->throw new UnsupportedOperationException(m.getName());
        });}
        ResultSet result(String q){
            List<String[]> rows;
            if(q.equals("SHOW transaction_read_only"))rows=Collections.singletonList(new String[]{denyReadOnly?"off":"on"});
            else if(q.equals("SHOW transaction_isolation"))rows=Collections.singletonList(new String[]{"repeatable read"});
            else if(q.contains("has_schema_privilege"))rows=Collections.singletonList(new String[]{"true"});
            else if(q.contains("flyway_schema_history"))rows=Collections.singletonList(new String[]{"81","123","true"});
            else if(q.startsWith("SELECT n.nspname,c.relname,c.relkind"))rows=Collections.singletonList(new String[]{"public","thing","r","p"});
            else if(q.startsWith("SELECT n.nspname,c.relname,a.attname"))rows=added?List.of(new String[]{"public","thing","id","integer","true","false","",""},new String[]{"public","thing","extra","text","false","false","",""}):Collections.singletonList(new String[]{"public","thing","id","integer","true","false","",""});
            else rows=List.of();
            int[] i={-1};
            return proxy(ResultSet.class,(o,m,a)->switch(m.getName()){
                case "next"->++i[0]<rows.size();case "close"->null;case "getString","getObject"->rows.get(i[0])[(int)a[0]-1];
                case "getBoolean"->Boolean.parseBoolean(rows.get(i[0])[(int)a[0]-1]);
                case "getMetaData"->proxy(ResultSetMetaData.class,(x,y,z)->y.getName().equals("getColumnCount")?(rows.isEmpty()?1:rows.getFirst().length):null);
                default->throw new UnsupportedOperationException(m.getName());
            });
        }
    }
    static void catalog()throws Exception{
        var f=new Fake();var c=new PostgresCatalog(f.ds(),"public",2,100);
        var a=c.collect();check(a.facts().size()==3&&a.edges().size()==1,"catalog fixture");
        check(f.closed&&f.rollback&&f.auto&&!f.ro&&f.isolation==Connection.TRANSACTION_READ_COMMITTED,"pool restoration");
        f.added=true;var b=c.collect();check(b.facts().size()==4,"schema delta");
        var bad=new Fake();bad.denyReadOnly=true;
        try{new PostgresCatalog(bad.ds(),"public",2,100).collect();throw new AssertionError("read-only");}catch(SQLException expected){}
        check(bad.queries==1&&bad.rollback&&bad.closed&&bad.auto&&!bad.ro,"fail closed before catalog");
    }
    static void coordinator()throws Exception{
        var store=new MemoryStore();String id=digest("a");var f=new Fact(id,"A",digest("data"),VERSION,"CANDIDATE");
        var graph=Snapshot.of(REV,Map.of(id,f),Map.of());
        var fail=new java.util.concurrent.atomic.AtomicBoolean();
        SyncCoordinator.LeasePort lease=ttl->new SyncCoordinator.Lease(){public boolean valid(){return true;}public boolean authorize(String hash){return true;}public void close(){}};
        try(var c=new SyncCoordinator(store,lease,()->{if(fail.get())throw new IOException();return graph;},Duration.ofSeconds(3))){
            c.submit();waitFor(c);check(store.current()==graph&&c.status().state()==SyncCoordinator.State.SUCCEEDED,"commit");
            c.submit();waitFor(c);check(c.status().noOp(),"no-op");
            fail.set(true);c.submit();waitFor(c);check(store.current()==graph&&c.status().state()==SyncCoordinator.State.DEGRADED,"preserve");
        }
    }
    static void waitFor(SyncCoordinator c)throws Exception{for(int i=0;i<200;i++){if(c.status().state()!=SyncCoordinator.State.RUNNING){Thread.sleep(30);return;}Thread.sleep(10);}throw new AssertionError("timeout");}
    static void watcher()throws Exception{
        Path root=Files.createTempDirectory("auto02-watch");
        try{Path f=root.resolve("backend/A.java");Files.createDirectories(f.getParent());Files.writeString(f,"class A{}");var w=new DevSourceWatcher(root);
            check(!w.poll()&&!w.poll(),"initial");Files.writeString(f,"class B{}");check(!w.poll()&&w.poll()&&!w.poll(),"debounce");
            var canonicalWatcher=new DevSourceWatcher(root.toRealPath());
            check(!canonicalWatcher.poll()&&!canonicalWatcher.poll(),"canonical root");
            Path alias=root.resolve("alias");
            boolean linked=false;
            try{Files.createSymbolicLink(alias,root.resolve("backend"));linked=true;}
            catch(UnsupportedOperationException|IOException|SecurityException unavailable){
                // Windows may require developer mode or privilege to create a test symlink.
                System.out.println("WATCH_SYMLINK_FIXTURE_UNAVAILABLE");
            }
            if(linked){
                try{new DevSourceWatcher(alias);throw new AssertionError("symlink root accepted");}
                catch(IllegalArgumentException expected){}
            }
        }finally{try(var files=Files.walk(root)){for(Path p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
