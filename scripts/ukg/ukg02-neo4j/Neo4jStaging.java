package com.sakhtyar.knowledge.ukg;

import java.time.*;
import java.util.*;
import org.neo4j.driver.*;
import static com.sakhtyar.knowledge.ukg.GraphCore.*;
import com.sakhtyar.knowledge.ukg.GraphCore.Error;
import com.sakhtyar.knowledge.ukg.GraphSnapshots.Snapshot;

/** Disposable TEST-only adapter. No Spring registration, no production admission. */
public final class Neo4jStaging {
    private final Driver driver;
    private static final TransactionConfig TX=TransactionConfig.builder().withTimeout(Duration.ofSeconds(15)).build();
    private static final List<String> DDL=List.of(
        "CREATE CONSTRAINT ukg02_schema IF NOT EXISTS FOR (n:Ukg02Schema) REQUIRE n.id IS UNIQUE",
        "CREATE CONSTRAINT ukg02_snapshot IF NOT EXISTS FOR (n:Ukg02Snapshot) REQUIRE n.id IS UNIQUE",
        "CREATE CONSTRAINT ukg02_node IF NOT EXISTS FOR (n:Ukg02Node) REQUIRE n.id IS UNIQUE",
        "CREATE CONSTRAINT ukg02_edge IF NOT EXISTS FOR ()-[r:UKG02_REL]-() REQUIRE r.id IS UNIQUE",
        "CREATE INDEX ukg02_node_version IF NOT EXISTS FOR (n:Ukg02Node) ON (n.version)");
    public Neo4jStaging(Driver driver){this.driver=Objects.requireNonNull(driver);}
    public void migrate(){
        String checksum=hash(DDL.toArray(String[]::new));
        try(var s=driver.session()){
            var old=s.run("MATCH (m:Ukg02Schema) RETURN m.id AS id,m.checksum AS checksum").list();
            for(var r:old) require(r.get("id").asInt()==1&&checksum.equals(r.get("checksum").asString()),Error.INCOMPATIBLE);
            for(String ddl:DDL)s.run(ddl,Map.of(),TX).consume();
            s.executeWrite(tx->{var r=tx.run("MERGE (m:Ukg02Schema {id:1}) ON CREATE SET m.checksum=$hash RETURN m.checksum AS checksum",Map.of("hash",checksum)).single();require(checksum.equals(r.get("checksum").asString()),Error.INCOMPATIBLE);return null;},TX);
        }
    }
    static String versionKey(Version v){return hash(v.namespace().owner().toString(),v.namespace().caseId().toString(),v.namespace().scope().name(),v.id().toString());}
    static Map<String,Object> proof(Evidence e){var m=new HashMap<String,Object>();m.put("source",e.sourceRef());m.put("revision",e.revision());m.put("sha256",e.sha256());m.put("firstLine",e.firstLine());m.put("lastLine",e.lastLine());m.put("extractor",e.extractor());m.put("extractorVersion",e.extractorVersion());m.put("confidence",e.confidence());m.put("validFrom",e.validFrom().toString());m.put("validUntil",Objects.toString(e.validUntil(),""));return m;}
    public void stage(Snapshot snapshot,Instant now){
        var v=snapshot.version();require(v.namespace().scope()==Scope.TEST,Error.DENIED);
        require(validate(v,snapshot.nodes(),snapshot.edges(),now).equals(snapshot.receipt()),Error.INVALID);
        String id=versionKey(v);String content=snapshot.receipt().contentHash();
        try(var s=driver.session()) {s.executeWrite(tx->{
            var r=tx.run("MERGE (s:Ukg02Snapshot {id:$id}) ON CREATE SET s.hash=$hash,s.complete=false,s.owner=$owner,s.caseId=$caseId,s.scope='TEST',s.schema=$schema,s.revision=$revision,s.uuid=$uuid SET s.lock=coalesce(s.lock,0)+1 RETURN s.hash AS hash,s.complete AS complete",Map.of("id",id,"hash",content,"owner",v.namespace().owner().toString(),"caseId",v.namespace().caseId().toString(),"schema",v.schema(),"revision",v.sourceRevision(),"uuid",v.id().toString())).single();
            require(content.equals(r.get("hash").asString()),Error.DUPLICATE);
            if(r.get("complete").asBoolean())return null;
            var nodes=new ArrayList<Map<String,Object>>();
            for(Node n:snapshot.nodes()){var m=proof(n.evidence());m.put("id",hash(id,n.key()));m.put("version",id);m.put("key",n.key());m.put("kind",n.kind().name());m.put("legacyId",Objects.toString(n.legacyId(),""));m.put("tombstone",n.tombstone());var props=new TreeMap<>(n.properties());m.put("propertyKeys",new ArrayList<>(props.keySet()));m.put("propertyValues",props.values().stream().map(Property::canonical).toList());nodes.add(m);}
            for(int i=0;i<nodes.size();i+=250)tx.run("UNWIND $rows AS row CREATE (n:Ukg02Node) SET n=row",Map.of("rows",nodes.subList(i,Math.min(i+250,nodes.size())))).consume();
            var edges=new ArrayList<Map<String,Object>>();for(Edge e:snapshot.edges()){var m=proof(e.evidence());m.put("id",hash(id,e.key()));m.put("version",id);m.put("key",e.key());m.put("from",hash(id,e.from()));m.put("to",hash(id,e.to()));m.put("relation",e.relation().name());edges.add(m);}
            for(int i=0;i<edges.size();i+=250){var batch=edges.subList(i,Math.min(i+250,edges.size()));long count=tx.run("UNWIND $rows AS row MATCH (a:Ukg02Node {id:row.from}),(b:Ukg02Node {id:row.to}) CREATE (a)-[r:UKG02_REL]->(b) SET r=row RETURN count(r) AS count",Map.of("rows",batch)).single().get("count").asLong();require(count==batch.size(),Error.ORPHAN);}
            tx.run("MATCH (s:Ukg02Snapshot {id:$id}) SET s.complete=true,s.nodes=$nodes,s.edges=$edges",Map.of("id",id,"nodes",nodes.size(),"edges",edges.size())).consume();return null;
        },TX);}
    }
}
