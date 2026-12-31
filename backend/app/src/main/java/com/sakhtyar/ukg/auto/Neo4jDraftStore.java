package com.sakhtyar.ukg.auto;

import java.time.Duration;
import java.util.*;
import java.util.function.Supplier;
import org.neo4j.driver.*;
import static com.sakhtyar.ukg.auto.DraftGraph.*;
import static com.sakhtyar.ukg.auto.EngineeringGraph.*;

/**
 * Private, local-only engineering draft repository. No public Cypher entry point,
 * publication API, or PostgreSQL mutation. All graph writes use fixed statements.
 * Snapshot data + validation + pointer + audit commit in ONE explicit transaction.
 */
public final class Neo4jDraftStore implements Store, AutoCloseable {
    private static final String[] CONSTRAINTS={
        "CREATE CONSTRAINT ukg03d_scope_v1 IF NOT EXISTS FOR (n:UKG03DraftScope) REQUIRE n.key IS UNIQUE",
        "CREATE CONSTRAINT ukg03d_version_v1 IF NOT EXISTS FOR (n:UKG03DraftVersion) REQUIRE n.key IS UNIQUE",
        "CREATE CONSTRAINT ukg03d_fact_v1 IF NOT EXISTS FOR (n:UKG03DraftFact) REQUIRE n.key IS UNIQUE",
        "CREATE CONSTRAINT ukg03d_audit_v1 IF NOT EXISTS FOR (n:UKG03DraftAudit) REQUIRE n.key IS UNIQUE"};
    private static final String[] INDEXES={
        "CREATE INDEX ukg03d_fact_scope_version_v1 IF NOT EXISTS FOR (n:UKG03DraftFact) ON (n.scope,n.version)",
        "CREATE INDEX ukg03d_version_scope_generation_v1 IF NOT EXISTS FOR (n:UKG03DraftVersion) ON (n.scope,n.generation)"};
    private static final Map<String,String> EXPECTED=Map.of("ukg03d_scope_v1","UKG03DraftScope",
        "ukg03d_version_v1","UKG03DraftVersion","ukg03d_fact_v1","UKG03DraftFact","ukg03d_audit_v1","UKG03DraftAudit");
    private static final TransactionConfig TX=TransactionConfig.builder().withTimeout(Duration.ofSeconds(60)).build();
    private final Supplier<Driver> supplier; private final String scope;private final int retention;
    private final boolean allowSchema;
    private final Runnable beforePointer;
    private Driver driver;private boolean ready,closed;
    private record Reservation(long fence,long generation,String head){}
    private final ThreadLocal<Reservation> reservations=new ThreadLocal<>();
    public Neo4jDraftStore(Supplier<Driver> driver,String name,int retention,boolean allowSchema){
        this(driver,name,retention,allowSchema,()->{});
    }
    Neo4jDraftStore(Supplier<Driver> driver,String name,int retention,boolean allowSchema,Runnable beforePointer){
        this.supplier=Objects.requireNonNull(driver);this.scope=scope(name);this.beforePointer=Objects.requireNonNull(beforePointer);
        if(retention<2||retention>100)throw new IllegalArgumentException("RETENTION_LIMIT");
        this.retention=retention;this.allowSchema=allowSchema;
    }
    private static Map<String,Object> params(Object... pairs){
        var m=new HashMap<String,Object>();for(int i=0;i<pairs.length;i+=2)m.put((String)pairs[i],pairs[i+1]);return m;
    }
    private synchronized Driver connection(){
        if(closed)throw new IllegalStateException("STORE_CLOSED");
        if(driver==null)driver=supplier.get();
        if(!ready){
            if(allowSchema){
                for(String q:CONSTRAINTS)try(var s=driver.session();var tx=s.beginTransaction(TX)){tx.run(q).consume();tx.commit();}
                for(String q:INDEXES)try(var s=driver.session();var tx=s.beginTransaction(TX)){tx.run(q).consume();tx.commit();}
                for(String name:List.of("ukg03d_fact_scope_version_v1","ukg03d_version_scope_generation_v1"))
                    try(var s=driver.session();var tx=s.beginTransaction(TX)){
                        tx.run("CALL db.awaitIndex($name,30)",params("name",name)).consume();tx.commit();
                    }
            }
            try(var s=driver.session();var tx=s.beginTransaction(TX)){
                var seen=new HashSet<String>();
                var result=tx.run("SHOW CONSTRAINTS YIELD name,type,labelsOrTypes,properties WHERE name IN $names RETURN name,type,labelsOrTypes,properties",
                    params("names",new ArrayList<>(EXPECTED.keySet())));
                while(result.hasNext()){
                    var r=result.next();String name=r.get("name").asString();
                    if(!r.get("type").asString().equals("UNIQUENESS")
                        ||!r.get("labelsOrTypes").asList(Value::asString).equals(List.of(EXPECTED.get(name)))
                        ||!r.get("properties").asList(Value::asString).equals(List.of("key")))throw new IllegalStateException("SCHEMA_MISMATCH");
                    seen.add(name);
                }
                if(!seen.equals(EXPECTED.keySet()))throw new IllegalStateException("SCHEMA_REQUIRED");
                var names=List.of("ukg03d_fact_scope_version_v1","ukg03d_version_scope_generation_v1");
                seen.clear();
                var indexes=tx.run("SHOW INDEXES YIELD name,type,state,labelsOrTypes,properties WHERE name IN $names RETURN name,type,state,labelsOrTypes,properties",
                        params("names",names));
                while(indexes.hasNext()){
                    var r=indexes.next();String name=r.get("name").asString();boolean fact=name.equals(names.getFirst());
                    if(!r.get("type").asString().equals("RANGE")||!r.get("state").asString().equals("ONLINE")
                        ||!r.get("labelsOrTypes").asList(Value::asString).equals(List.of(fact?"UKG03DraftFact":"UKG03DraftVersion"))
                        ||!r.get("properties").asList(Value::asString).equals(List.of("scope",fact?"version":"generation")))
                        throw new IllegalStateException("SCHEMA_INDEX_REQUIRED");
                    seen.add(name);
                }
                if(!seen.equals(new HashSet<>(names)))throw new IllegalStateException("SCHEMA_INDEX_REQUIRED");
                tx.commit();
            }
            ready=true;
        }
        return driver;
    }
    private Session session(){return connection().session();}
    private Reservation reserved(){var r=reservations.get();if(r==null)throw new IllegalStateException("FENCE_REQUIRED");return r;}
    @Override public void begin(long fence){begin(fence,Duration.ofSeconds(60));}
    @Override public void begin(long fence,Duration budget){
        long started=System.nanoTime();
        if(fence<=0||reservations.get()!=null)throw new IllegalArgumentException("FENCE_REQUIRED");
        try(var s=session();var tx=s.beginTransaction(TX)){
            long millis=Math.min(60000,budget.minusNanos(System.nanoTime()-started).toMillis());
            if(millis<=0||Thread.currentThread().isInterrupted())throw new IllegalStateException("DEADLINE");
            // Dependent assignment obtains exclusive scope-node lock before predicate.
            var result=tx.run("""
                MERGE (h:UKG03DraftScope {key:$scope})
                ON CREATE SET h.generation=0,h.fence=0,h.guard=0,h.head='',h.approvedHead='',h.schema=$schema
                SET h.guard=h.guard+1
                WITH h WHERE h.schema=$schema AND h.fence < $fence
                SET h.fence=$fence,h.deadline=datetime.realtime().epochMillis+$budget
                RETURN h.generation AS generation,h.head AS head
                """,params("scope",scope,"schema",SCHEMA,"fence",fence,"budget",millis));
            if(!result.hasNext())throw new IllegalStateException("STALE_FENCE");
            var r=result.single();var reservation=new Reservation(fence,r.get("generation").asLong(),r.get("head").asString());
            tx.commit();reservations.set(reservation);
        }
    }
    @Override public void end(){reservations.remove();}
    public Snapshot current(){
        var reservation=reservations.get();
        try(var s=session();var tx=s.beginTransaction(TX)){
            String id;
            if(reservation!=null)id=reservation.head();
            else{
                var result=tx.run("MATCH (h:UKG03DraftScope {key:$scope,schema:$schema}) RETURN h.head AS head",params("scope",scope,"schema",SCHEMA));
                id=result.hasNext()?result.single().get("head").asString():"";
            }
            Snapshot graph=id.isEmpty()?null:read(tx,id);tx.commit();return graph;
        }
    }
    private Snapshot read(Transaction tx,String id){
        token(id);
        var meta=tx.run("MATCH (v:UKG03DraftVersion {key:$id,scope:$scope,schema:$schema,status:'VALID_DRAFT'}) RETURN v.revision AS revision,v.hash AS hash,v.facts AS facts,v.edges AS edges,v.parent AS parent,v.generation AS generation,v.sourceHash AS sourceHash,v.catalogHash AS catalogHash",
            params("id",id,"scope",scope,"schema",SCHEMA)).single();
        Snapshot snap=readGraph(tx,id,meta.get("revision").asString(),meta.get("hash").asString(),meta.get("facts").asInt(),meta.get("edges").asInt());
        var v=version(scope,meta.get("parent").asString(),meta.get("generation").asLong(),snap);
        if(!v.id().equals(id)||!v.sourceHash().equals(meta.get("sourceHash").asString())||!v.catalogHash().equals(meta.get("catalogHash").asString()))
            throw new IllegalStateException("VERSION_INTEGRITY");
        return snap;
    }
    private Snapshot readGraph(Transaction tx,String id,String revision,String hash,int nf,int ne){
        if(nf<1||ne<0||(long)nf+ne>LIMIT)throw new IllegalStateException("STORED_LIMIT");
        var fs=new HashMap<String,Fact>();var es=new HashMap<String,Edge>();
        var p=params("scope",scope,"id",id);
        var rows=tx.run("MATCH (n:UKG03DraftFact {scope:$scope,version:$id}) RETURN n.id AS id,n.kind AS kind,n.hash AS hash,n.provenance AS provenance,n.confidence AS confidence,n.key AS key,n.partition AS partition,n.pathHash AS pathHash,n.blobHash AS blobHash,n.firstLine AS firstLine,n.lastLine AS lastLine,n.extractorVersion AS extractorVersion",p);
        while(rows.hasNext()){
            var r=rows.next();var f=new Fact(r.get("id").asString(),r.get("kind").asString(),r.get("hash").asString(),r.get("provenance").asString(),r.get("confidence").asString(),r.get("pathHash").isNull()?null:
                    new Evidence(r.get("pathHash").asString(),r.get("blobHash").asString(),r.get("firstLine").asInt(),r.get("lastLine").asInt(),r.get("extractorVersion").asString()));
            if(!r.get("key").asString().equals(factKey(scope,id,f.id()))||!r.get("partition").asString().equals(partition(f))
                    ||fs.putIfAbsent(f.id(),f)!=null||fs.size()>nf)throw new IllegalStateException("STORED_FACT_INTEGRITY");
        }
        rows=tx.run("MATCH (a:UKG03DraftFact {scope:$scope,version:$id})-[e:UKG03_DRAFT_EDGE]->(b) RETURN a.id AS source,b.id AS target,b.scope AS targetScope,b.version AS targetVersion,e.kind AS kind,e.confidence AS confidence,e.id AS id,e.scope AS scope,e.version AS version,e.evidence AS evidence",p);
        while(rows.hasNext()){
            var r=rows.next();var e=new Edge(r.get("source").asString(),r.get("target").asString(),r.get("kind").asString(),r.get("confidence").asString(),r.get("evidence").asList(Value::asString));
            if(!r.get("targetScope").asString("").equals(scope)||!r.get("targetVersion").asString("").equals(id)
                ||!r.get("scope").asString("").equals(scope)||!r.get("version").asString("").equals(id)
                ||!e.id().equals(r.get("id").asString())||es.putIfAbsent(e.id(),e)!=null||es.size()>ne)throw new IllegalStateException("STORED_EDGE_INTEGRITY");
        }
        if(tx.run("MATCH (b:UKG03DraftFact {scope:$scope,version:$id})<-[e:UKG03_DRAFT_EDGE]-(a) WHERE a.scope IS NULL OR a.version IS NULL OR a.scope<>$scope OR a.version<>$id RETURN count(e) AS count",p).single().get("count").asLong()!=0)
            throw new IllegalStateException("STORED_INBOUND_SCOPE");
        if(fs.size()!=nf||es.size()!=ne)throw new IllegalStateException("STORED_COUNT");
        return new Snapshot(revision,fs,es,hash);
    }
    private boolean lock(Transaction tx,Reservation r){
        var result=tx.run("""
            MATCH (h:UKG03DraftScope {key:$scope,schema:$schema})
            SET h.guard=h.guard+1
            WITH h WHERE h.fence=$fence AND h.generation=$generation AND h.head=$head
                  AND h.deadline>datetime.realtime().epochMillis
            RETURN h.key AS key
            """,params("scope",scope,"schema",SCHEMA,"fence",r.fence(),"generation",r.generation(),"head",r.head()));
        return result.hasNext()&&result.single().get("key").asString().equals(scope);
    }
    @Override public boolean compareAndSet(Snapshot expected,Snapshot next){
        Objects.requireNonNull(next);var r=reserved();
        try(var s=session();var tx=s.beginTransaction(TX)){
            if(!lock(tx,r))return false;
            Snapshot actual=r.head().isEmpty()?null:read(tx,r.head());
            if(!Objects.equals(expected,actual))return false;
            if(Objects.equals(actual,next)){tx.commit();return true;}
            long count=tx.run("MATCH (v:UKG03DraftVersion {scope:$scope}) RETURN count(v) AS count",params("scope",scope)).single().get("count").asLong();
            // Fail closed rather than silently deleting ancestors or approved data.
            if(count>=retention)throw new IllegalStateException("RETENTION_CAPACITY");
            var v=version(scope,r.head(),r.generation()+1,next);
            tx.run("""
                CREATE (v:UKG03DraftVersion {key:$id,scope:$scope,schema:$schema,parent:$parent,
                  revision:$revision,sourceHash:$sourceHash,catalogHash:$catalogHash,hash:$hash,
                  generation:$generation,facts:$facts,edges:$edges,status:'STAGING',completeness:'INTEGRATED_DRAFT',
                  createdAt:datetime.realtime(),publicationAllowed:false})
                """,params("id",v.id(),"scope",scope,"schema",SCHEMA,"parent",v.parent(),"revision",v.revision(),
                    "sourceHash",v.sourceHash(),"catalogHash",v.catalogHash(),"hash",v.contentHash(),"generation",v.generation(),"facts",v.facts(),"edges",v.edges())).consume();
            var facts=new ArrayList<Map<String,Object>>(BATCH);
            for(Fact f:next.facts().values()){
                var row=params("key",factKey(scope,v.id(),f.id()),"id",f.id(),"kind",f.kind(),"hash",f.hash(),
                        "provenance",f.provenance(),"confidence",f.confidence(),"partition",partition(f));
                if(f.evidence()!=null){var ev=f.evidence();row.putAll(params("pathHash",ev.pathHash(),"blobHash",ev.blobHash(),
                        "firstLine",ev.firstLine(),"lastLine",ev.lastLine(),"extractorVersion",ev.extractorVersion()));}
                facts.add(row);
                if(facts.size()==BATCH){writeFacts(tx,v.id(),facts);facts.clear();}
            }
            if(!facts.isEmpty())writeFacts(tx,v.id(),facts);
            var edges=new ArrayList<Map<String,Object>>(BATCH);
            for(Edge e:next.edges().values()){
                edges.add(params("from",factKey(scope,v.id(),e.from()),"to",factKey(scope,v.id(),e.to()),"id",e.id(),"kind",e.kind(),"confidence",e.confidence(),"evidence",e.evidence()));
                if(edges.size()==BATCH){writeEdges(tx,v.id(),edges);edges.clear();}
            }
            if(!edges.isEmpty())writeEdges(tx,v.id(),edges);
            Snapshot staged=readGraph(tx,v.id(),v.revision(),v.contentHash(),v.facts(),v.edges());
            if(!next.equals(staged))throw new IllegalStateException("STAGE_HASH");
            var delta=diff(actual,next);
            beforePointer.run(); // internal fixture fault injection; production callback is a no-op
            if(Thread.currentThread().isInterrupted())throw new IllegalStateException("CANCELLED");
            if(!switchPointer(tx,r,v.id(),"SYNC",delta.added().size(),delta.modified().size(),delta.removed().size(),delta.edgesAdded().size(),delta.edgesRemoved().size()))return false;
            tx.commit();return true;
        }
    }
    private void writeFacts(Transaction tx,String id,List<Map<String,Object>> rows){
        if(Thread.currentThread().isInterrupted())throw new IllegalStateException("CANCELLED");
        long n=tx.run("""
            UNWIND $rows AS row CREATE (n:UKG03DraftFact)
            SET n=row,n.scope=$scope,n.version=$id RETURN count(n) AS count
            """,params("scope",scope,"id",id,"rows",rows)).single().get("count").asLong();
        if(n!=rows.size())throw new IllegalStateException("FACT_BATCH");
    }
    private void writeEdges(Transaction tx,String id,List<Map<String,Object>> rows){
        if(Thread.currentThread().isInterrupted())throw new IllegalStateException("CANCELLED");
        long n=tx.run("""
            UNWIND $rows AS row
            MATCH (a:UKG03DraftFact {key:row.from,scope:$scope,version:$id})
            MATCH (b:UKG03DraftFact {key:row.to,scope:$scope,version:$id})
            CREATE (a)-[e:UKG03_DRAFT_EDGE {id:row.id,kind:row.kind,confidence:row.confidence,evidence:row.evidence,scope:$scope,version:$id}]->(b)
            RETURN count(e) AS count
            """,params("scope",scope,"id",id,"rows",rows)).single().get("count").asLong();
        if(n!=rows.size())throw new IllegalStateException("EDGE_BATCH");
    }
    private boolean switchPointer(Transaction tx,Reservation r,String id,String action,int added,int modified,int removed,int ea,int er){
        var result=tx.run("""
            MATCH (h:UKG03DraftScope {key:$scope,schema:$schema})
            MATCH (v:UKG03DraftVersion {key:$id,scope:$scope,schema:$schema})
            WHERE h.fence=$fence AND h.generation=$generation AND h.head=$head
                AND h.deadline>datetime.realtime().epochMillis
                AND (($action='SYNC' AND v.status='STAGING') OR ($action='ROLLBACK' AND v.status='VALID_DRAFT'))
            SET v.status='VALID_DRAFT',h.head=$id,h.generation=h.generation+1
            CREATE (:UKG03DraftAudit {key:$audit,scope:$scope,action:$action,previous:$head,target:$id,
               generation:h.generation,fence:$fence,at:datetime.realtime(),added:$added,modified:$modified,
               removed:$removed,edgesAdded:$ea,edgesRemoved:$er,publicationAllowed:false})
            RETURN h.generation AS generation
            """,params("scope",scope,"schema",SCHEMA,"id",id,"fence",r.fence(),"generation",r.generation(),"head",r.head(),
                "action",action,"audit",digest(scope,Long.toString(r.generation()+1)), "added",added,"modified",modified,"removed",removed,"ea",ea,"er",er));
        return result.hasNext()&&result.single().get("generation").asLong()==r.generation()+1;
    }
    /** Internal, local draft history; no HTTP/agent registration. */
    public List<Version> history(long beforeGeneration,int limit){
        if(beforeGeneration<1||limit<1||limit>MAX_PAGE)throw new IllegalArgumentException("PAGE_LIMIT");
        try(var s=session();var tx=s.beginTransaction(TX)){
            var out=new ArrayList<Version>();
            var rows=tx.run("""
                MATCH (v:UKG03DraftVersion {scope:$scope,schema:$schema,status:'VALID_DRAFT'})
                WHERE v.generation<$before RETURN v ORDER BY v.generation DESC LIMIT $limit
                """,params("scope",scope,"schema",SCHEMA,"before",beforeGeneration,"limit",limit));
            while(rows.hasNext()){
                var v=rows.next().get("v");out.add(new Version(v.get("key").asString(),v.get("parent").asString(),v.get("revision").asString(),
                        v.get("sourceHash").asString(),v.get("catalogHash").asString(),v.get("hash").asString(),v.get("generation").asLong(),v.get("facts").asInt(),v.get("edges").asInt()));
            }
            tx.commit();return List.copyOf(out);
        }
    }
    public DiffPage compare(String before,String after,int offset,int limit){
        try(var s=session();var tx=s.beginTransaction(TX)){
            var page=diffPage(read(tx,before),read(tx,after),offset,limit);tx.commit();return page;
        }
    }
    public List<Impact> impact(String version,Set<String> ids,int depth,int limit){
        try(var s=session();var tx=s.beginTransaction(TX)){
            var result=DraftGraph.impact(read(tx,version),ids,depth,limit);tx.commit();return result;
        }
    }
    /** Internal draft rollback only, caller must own a fresh fence; never alters published knowledge. */
    boolean rollbackDraft(String target){
        var r=reserved();
        if(r.head().isEmpty()||r.head().equals(target))return false;
        try(var s=session();var tx=s.beginTransaction(TX)){
            if(!lock(tx,r))return false;
            Snapshot old=read(tx,r.head()),next=read(tx,target);var d=diff(old,next);
            if(!switchPointer(tx,r,target,"ROLLBACK",d.added().size(),d.modified().size(),d.removed().size(),d.edgesAdded().size(),d.edgesRemoved().size()))return false;
            tx.commit();return true;
        }
    }
    @Override public synchronized void close(){closed=true;if(driver!=null){driver.close();driver=null;}}
}
