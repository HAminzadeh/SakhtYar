package com.sakhtyar.knowledge.ukg;
import java.time.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.neo4j.driver.*;
import static com.sakhtyar.knowledge.ukg.GraphCore.*;
import com.sakhtyar.knowledge.ukg.GraphSnapshots.Snapshot;
public class Neo4jStagingSmoke {
 public static void main(String[] args){
  String uri=System.getenv("APP_UKG_GRAPH_URI");if(uri==null||!uri.matches("bolt\\+s://localhost:[0-9]+"))throw new IllegalStateException("Fixture URI required");
  var config=Config.builder().withConnectionTimeout(3,TimeUnit.SECONDS).withConnectionAcquisitionTimeout(4,TimeUnit.SECONDS).withMaxConnectionPoolSize(2).withMaxTransactionRetryTime(0,TimeUnit.SECONDS).build();
  try(var driver=GraphDatabase.driver(uri,AuthTokens.basic("neo4j",System.getenv("APP_UKG_GRAPH_PASSWORD")),config)){
   var adapter=new Neo4jStaging(driver);adapter.migrate();adapter.migrate();
   var now=Instant.now();var ns=new Namespace(UUID.randomUUID(),UUID.randomUUID(),Scope.TEST);var v=new Version(ns,UUID.randomUUID(),2,"fixture");var ev=new Evidence("synthetic","fixture",hash("fixture"),1,1,"test","1",1,now,null);
   String a=hash("a"),b=hash("b");var n=new Node(v,a,Kind.RULE,null,Map.of("name",new Text("' MATCH (n) DETACH DELETE n //")),ev,false);var m=new Node(v,b,Kind.CONCEPT,null,Map.of(),ev,false);var e=new Edge(v,a,Relation.CONSTRAINS,b,ev);var snapshot=Snapshot.checked(v,List.of(n,m),List.of(e),now);
   adapter.stage(snapshot,now);adapter.stage(snapshot,now);
   try(var s=driver.session()){
    if(s.run("MATCH (n:Ukg02Node) RETURN count(n) AS c").single().get("c").asInt()!=2)throw new AssertionError("node count");
    if(s.run("MATCH ()-[r:UKG02_REL]->() RETURN count(r) AS c").single().get("c").asInt()!=1)throw new AssertionError("edge count");
    if(s.run("MATCH (n:Ukg02Schema) RETURN count(n) AS c").single().get("c").asInt()!=1)throw new AssertionError("ledger count");
    try(var tx=s.beginTransaction()){tx.run("CREATE (:Ukg02RollbackFixture)").consume();tx.rollback();}
    if(s.run("MATCH (n:Ukg02RollbackFixture) RETURN count(n) AS c").single().get("c").asInt()!=0)throw new AssertionError("rollback");
   }
   try{adapter.stage(Snapshot.checked(v,List.of(n),List.of(),now),now);throw new AssertionError("collision accepted");}catch(Rejected ex){if(ex.code!=GraphCore.Error.DUPLICATE)throw ex;}
   System.out.println("NEO4J STAGING PASS");
  }
 }
}
