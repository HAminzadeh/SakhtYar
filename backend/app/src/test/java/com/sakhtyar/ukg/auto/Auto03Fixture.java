package com.sakhtyar.ukg.auto;

import java.util.*;
import static com.sakhtyar.ukg.auto.DraftGraph.*;
import static com.sakhtyar.ukg.auto.EngineeringGraph.*;

public final class Auto03Fixture {
    static final String REV="b".repeat(40);
    static void check(boolean value,String msg){if(!value)throw new AssertionError(msg);}
    static Snapshot graph(String value){
        String a=digest("A"),b=digest("B");
        var fa=new Fact(a,"JAVA_SYMBOL",digest(value),VERSION,"CANDIDATE",new Evidence(digest("path"),digest("blob"),1,2,"1"));
        var fb=new Fact(b,"PG_TABLE",digest("table"),VERSION,"CATALOG_OBSERVED");
        var edge=new Edge(a,b,"USES","CANDIDATE",new TreeSet<>(Set.of(digest("evidence1"),digest("evidence2"))).stream().toList());var self=new Edge(a,a,"CALLS","CANDIDATE");
        return Snapshot.of(REV,Map.of(a,fa,b,fb),Map.of(edge.id(),edge,self.id(),self));
    }
    static void schema(){
        var x=graph("x");var y=graph("y");String scope=scope("local"),other=scope("fixture-"+"a".repeat(32));
        var v=version(scope,"",1,x);var v2=version(scope,v.id(),2,y);
        check(!v.id().equals(version(other,"",1,x).id()),"scope");
        check(!v.sourceHash().equals(v2.sourceHash())&&v.catalogHash().equals(v2.catalogHash()),"source/catalog hash separation");
        check(diffPage(x,y,0,1).total()==1,"diff modified");
        check(DraftGraph.impact(x,Set.of(digest("B")),5,10).size()==2,"impact self loop");
        try{scope("prod");throw new AssertionError("scope");}catch(IllegalArgumentException expected){}
        try{var bad=new Edge(digest("missing"),digest("A"),"USES","CANDIDATE");Snapshot.of(REV,x.facts(),Map.of(bad.id(),bad));throw new AssertionError("orphan");}catch(IllegalArgumentException expected){}
    }
    static void evidence()throws Exception{
        var a=graph("x");var edge=a.edges().values().stream().filter(e->!e.evidence().isEmpty()).findFirst().orElseThrow();
        var replacement=new Edge(edge.from(),edge.to(),edge.kind(),edge.confidence(),List.of(digest("new detail")));
        var edges=new HashMap<>(a.edges());edges.put(replacement.id(),replacement);
        var b=Snapshot.of(REV,a.facts(),edges);
        var delta=diff(a,b);check(delta.edgesAdded().contains(edge.id())&&delta.edgesRemoved().contains(edge.id()),"evidence delta");
        check(apply(a,b,delta).equals(b),"evidence update");
        String bid=digest("build"),source=digest("source");
        var lines=new ArrayList<String>();for(var f:a.facts().values()){
            var base=String.join("\t","F",f.id(),f.kind(),f.hash(),f.provenance(),f.confidence());
            if(f.evidence()!=null){var ev=f.evidence();base+="\t"+String.join("\t",ev.pathHash(),ev.blobHash(),Integer.toString(ev.firstLine()),Integer.toString(ev.lastLine()),ev.extractorVersion());}
            lines.add(base);
        }
        for(var e:a.edges().values())lines.add(String.join("\t","E",e.from(),e.to(),e.kind(),e.confidence())+(e.evidence().isEmpty()?"":"\t"+String.join(",",e.evidence())));
        Collections.sort(lines);
        byte[] raw=(String.join("\t",BuildManifest.EVIDENCE_SCHEMA,REV,bid,source,"COMPLETE_DRAFT")+"\n"+String.join("\n",lines)+"\n").getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        check(BuildManifest.read(new java.io.ByteArrayInputStream(raw),REV,bid,byteHash(raw)).snapshot().equals(a),"v2 evidence round trip");
    }
    static void pagination(){
        var x=graph("x");var page=diffPage(null,x,0,2);check(page.total()==4&&page.nextOffset()==2,"first page");
        var second=diffPage(null,x,2,2);check(second.nextOffset()==-1&&Collections.disjoint(page.changes(),second.changes()),"second page");
        try{diffPage(x,x,0,1001);throw new AssertionError("page limit");}catch(IllegalArgumentException expected){}
    }
    static Snapshot scaleGraph(){
        var f=new HashMap<String,Fact>();var e=new HashMap<String,Edge>();String first=null,prev=null;
        for(int i=0;i<100_000;i++){
            String id=digest("symbol",Integer.toString(i));if(first==null)first=id;
            f.put(id,new Fact(id,i%2==0?"JAVA_SYMBOL":"PG_TABLE",digest("evidence",id),VERSION,i%2==0?"CANDIDATE":"CATALOG_OBSERVED"));
            if(prev!=null){var edge=new Edge(prev,id,"DEPENDS_ON","CANDIDATE");e.put(edge.id(),edge);}prev=id;
        }
        var back=new Edge(prev,first,"DEPENDS_ON","CANDIDATE");e.put(back.id(),back);
        return Snapshot.of(REV,f,e);
    }
    static void scale(){
        long start=System.nanoTime();var x=scaleGraph();var v=version(scope("local"),"",1,x);
        check(v.facts()==100_000&&v.edges()==100_000,"scale counts");
        check(diffPage(null,x,0,1000).total()==200_000,"scale page");
        check(DraftGraph.impact(x,Set.of(digest("symbol","0")),4,100).size()==5,"scale impact");
        var rt=Runtime.getRuntime();
        System.out.printf("AUTO03_SCALE facts=%d edges=%d elapsedMs=%d heapUsedMiB=%d maxHeapMiB=%d%n",v.facts(),v.edges(),
            (System.nanoTime()-start)/1_000_000,(rt.totalMemory()-rt.freeMemory())/1048576,rt.maxMemory()/1048576);
    }
    public static void main(String[] args)throws Exception{schema();pagination();evidence();scale();System.out.println("AUTO03_JDK_FIXTURES=PASS groups=4");}
}
