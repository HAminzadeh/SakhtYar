package com.sakhtyar.ukg.auto;

import java.util.*;
import static com.sakhtyar.ukg.auto.DraftGraph.*;

/** Separate engineering draft schema. Does not extend or weaken GraphCore's public graph. */
public final class EngineeringGraph {
    private EngineeringGraph(){}
    public static final String SCHEMA="ukg03-engineering-draft/1";
    public static final int BATCH=1000, MAX_PAGE=1000;
    public record Version(String id,String parent,String revision,String sourceHash,String catalogHash,
                          String contentHash,long generation,int facts,int edges) {}
    public static String partition(Fact f){
        if(f.confidence().equals("CATALOG_OBSERVED"))return "CATALOG";
        if(f.kind().startsWith("EXPECTED_")||f.kind().startsWith("DRIFT_"))return "COMPARISON";
        return "SOURCE";
    }
    public static String scope(String name){
        if(!name.matches("local|fixture-[a-f0-9]{32}"))throw new IllegalArgumentException("DRAFT_SCOPE");
        return digest(SCHEMA,name);
    }
    public static Version version(String scope,String parent,long generation,Snapshot graph){
        token(scope); if(!parent.isEmpty())token(parent);
        if(generation<1||graph.facts().isEmpty())throw new IllegalArgumentException("DRAFT_EMPTY");
        var source=new HashMap<String,Fact>();var catalog=new HashMap<String,Fact>();
        graph.facts().forEach((k,f)->{if(partition(f).equals("CATALOG"))catalog.put(k,f);else source.put(k,f);});
        var se=new HashMap<String,Edge>();var ce=new HashMap<String,Edge>();
        graph.edges().forEach((k,e)->{if(e.confidence().equals("CATALOG_OBSERVED"))ce.put(k,e);else se.put(k,e);});
        String sh=hashGraph(source,se),ch=hashGraph(catalog,ce);
        return new Version(digest(SCHEMA,scope,parent,Long.toString(generation),graph.revision(),graph.fingerprint()),
                parent,graph.revision(),sh,ch,graph.fingerprint(),generation,graph.facts().size(),graph.edges().size());
    }
    public record Change(String kind,String id){}
    public record DiffPage(List<Change> changes,int total,int nextOffset){}
    /** Deterministic bounded page; whole in-memory comparison is capped by DraftGraph.LIMIT. */
    public static DiffPage diffPage(Snapshot before,Snapshot after,int offset,int size){
        if(offset<0||size<1||size>MAX_PAGE)throw new IllegalArgumentException("PAGE_LIMIT");
        var d=diff(before,after);var all=new ArrayList<Change>();
        add(all,"FACT_ADDED",d.added());add(all,"FACT_MODIFIED",d.modified());add(all,"FACT_REMOVED",d.removed());
        add(all,"EDGE_ADDED",d.edgesAdded());add(all,"EDGE_REMOVED",d.edgesRemoved());
        int from=Math.min(offset,all.size()),to=Math.min(from+size,all.size());
        return new DiffPage(List.copyOf(all.subList(from,to)),all.size(),to==all.size()?-1:to);
    }
    private static void add(List<Change> out,String kind,Set<String> ids){new TreeSet<>(ids).forEach(id->out.add(new Change(kind,id)));}
    public static String factKey(String scope,String version,String fact){return digest(scope,version,fact);}
}
