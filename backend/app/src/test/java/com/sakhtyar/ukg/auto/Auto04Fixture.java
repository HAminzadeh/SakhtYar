package com.sakhtyar.ukg.auto;

import java.time.*;
import java.util.*;
import static com.sakhtyar.ukg.auto.DraftGraph.*;

public final class Auto04Fixture {
    static final String A=digest("a"),B=digest("b"),C=digest("c"),D=digest("d");
    static final String REV="a".repeat(40);
    static void yes(boolean condition){if(!condition)throw new AssertionError();}
    static void fails(String code,Runnable r){try{r.run();throw new AssertionError("expected "+code);}catch(EngineeringReadModel.Fault e){yes(e.code.equals(code));}}
    static Snapshot graph(String revision,boolean extra){
        var facts=new HashMap<String,Fact>();var edges=new HashMap<String,Edge>();
        facts.put(A,new Fact(A,"JAVA_METHOD",digest("method"),VERSION,"STATIC_SOURCE_TARGET",new Evidence(digest("path"),digest("blob"),2,3,"fixture")));
        facts.put(B,new Fact(B,"JAVA_TEST",digest("test"),VERSION,"SOURCE_EVIDENCE"));
        facts.put(C,new Fact(C,"PG_TABLE",digest("schema"),VERSION,"CATALOG_OBSERVED"));
        if(extra)facts.put(D,new Fact(D,"MAVEN_MODULE",digest("module"),VERSION,"SOURCE_EVIDENCE"));
        for(var e:List.of(new Edge(B,A,"CALLS","CANDIDATE",List.of(digest("witness"))),new Edge(A,B,"CALLS","STATIC_SOURCE_TARGET"),new Edge(C,B,"USES","CANDIDATE")))edges.put(e.id(),e);
        return Snapshot.of(revision,facts,edges);
    }
    static EngineeringReadModel model(){var m=new EngineeringReadModel(Clock.systemUTC(),Duration.ofMinutes(5));m.accept(graph(REV,false));return m;}
    public static void paging(){
        var m=model();String id=m.state().current().snapshot();
        var p=m.search(id,EngineeringReadModel.Category.ALL,null,0,2);
        yes(p.items().size()==2&&p.nextOffset()==2&&p.incomplete());
        yes(m.search(id,EngineeringReadModel.Category.ALL,null,2,2).items().size()==1);
        yes(m.search(id,EngineeringReadModel.Category.SCHEMA,null,0,10).items().getFirst().id().equals(C));
        yes(m.search(id,EngineeringReadModel.Category.SYMBOL,A,0,10).items().size()==1);
        yes(m.evidence(id,A).items().getFirst().evidence().firstLine()==2);
        fails("PAGE_LIMIT",()->m.search(id,EngineeringReadModel.Category.ALL,null,0,101));
        fails("INVALID_ID",()->m.search(id,EngineeringReadModel.Category.ALL,"MATCH (n) RETURN n",0,10));
        fails("SNAPSHOT_NOT_AVAILABLE",()->m.evidence(digest("foreign"),A));
        fails("FACT_NOT_AVAILABLE",()->m.evidence(id,digest("foreign")));
    }
    public static void impact(){
        var m=model();String id=m.state().current().snapshot();
        var r=m.impact(id,A,4,10);
        yes(r.paths().size()==3&&!r.truncated()&&r.incomplete());
        yes(r.testCandidates().size()==1&&r.paths().get(1).candidate());
        yes(r.paths().get(1).path().getFirst().witnessHashes().size()==1);
        yes(m.impact(id,A,0,1).truncated());
        fails("IMPACT_LIMIT",()->m.impact(id,A,5,10));
    }
    public static void versions(){
        var m=model();String old=m.state().current().snapshot();m.accept(graph("b".repeat(40),true));
        String newer=m.state().current().snapshot();
        yes(m.state().previous().snapshot().equals(old));
        yes(m.diff(old,newer,0,10).total()==1);
        yes(m.evidence(old,A).stale());m.invalidate();yes(m.evidence(newer,A).stale());
        m.accept(graph("b".repeat(40),true));yes(!m.state().stale());
        yes(m.state().previous().snapshot().equals(old));
        m.accept(graph("c".repeat(40),false));fails("SNAPSHOT_NOT_AVAILABLE",()->m.evidence(old,A));
    }
    public static void policy(){
        var read=Set.of("OPERATIONS_READ");var admin=Set.of("OPERATIONS_READ","USER_MANAGE","AGENT_USE");
        yes(EngineeringAccess.permitted(read,true,"local",EngineeringAccess.Capability.READ));
        yes(!EngineeringAccess.permitted(read,true,"local",EngineeringAccess.Capability.RETRY));
        yes(!EngineeringAccess.permitted(Set.of("AGENT_USE"),true,"local",EngineeringAccess.Capability.DEVELOPER_CONTEXT));
        yes(!EngineeringAccess.permitted(admin,true,"foreign",EngineeringAccess.Capability.READ));
        yes(!EngineeringAccess.permitted(admin,false,"local",EngineeringAccess.Capability.READ));
        yes(EngineeringAccess.permitted(admin,true,"local",EngineeringAccess.Capability.RETRY));
        yes(EngineeringAccess.permitted(admin,true,"local",EngineeringAccess.Capability.DEVELOPER_CONTEXT));
    }
    public static void bounds(){
        var m=model();String id=m.state().current().snapshot();
        Thread.currentThread().interrupt();try{fails("QUERY_TIMEOUT",()->m.search(id,EngineeringReadModel.Category.ALL,null,0,10));}finally{Thread.interrupted();}
        var g=new EngineeringAccess.Admission();
        for(int i=0;i<8;i++)yes(g.run(()->true));
        fails("QUERY_BUSY",()->g.run(()->true));
    }
    public static void main(String[] args){paging();impact();versions();policy();bounds();System.out.println("AUTO04_FIXTURE=PASS groups=5");}
}
