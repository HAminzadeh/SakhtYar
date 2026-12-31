package com.sakhtyar.ukg.auto;

import java.time.*;
import java.util.*;
import static com.sakhtyar.ukg.auto.DraftGraph.*;

/** Bounded, immutable read model over a successful durable draft sync. No query language. */
public final class EngineeringReadModel {
    public static final String SCHEMA="ukg03-engineering-api/1";
    public static final int MAX_PAGE=100, MAX_DEPTH=4, MAX_VISITS=200;
    public enum Category { SYMBOL, MODULE, DEPENDENCY, SCHEMA, ALL }
    public record Version(String snapshot,String revision,String contentHash,String schemaHash,int nodes,int edges,Instant observedAt){}
    public record EvidenceRef(String pathHash,String blobHash,int firstLine,int lastLine,String extractorVersion){}
    public record Node(String id,String kind,String confidence,String hash,EvidenceRef evidence){}
    public record Link(String from,String to,String kind,String confidence,List<String> witnessHashes){}
    public record Page(Version version,List<Node> items,int nextOffset,boolean stale,boolean incomplete){}
    public record Path(Node node,List<Link> path,boolean candidate){}
    public record Impact(Version version,List<Path> paths,List<Node> testCandidates,boolean truncated,boolean stale,boolean incomplete,String testQualification){}
    public record ChangePage(Version before,Version after,List<EngineeringGraph.Change> changes,int nextOffset,int total,boolean stale,boolean incomplete){}
    public record State(Version current,Version previous,boolean stale){}
    public static final class Fault extends RuntimeException {
        public final String code;public Fault(String code){super(code);this.code=code;}
    }
    private record Entry(Version version,Snapshot graph){}
    private record Pair(Entry current,Entry previous){}
    private volatile Pair pair=new Pair(null,null);
    private volatile boolean invalidated;
    void invalidate(){invalidated=true;}
    private final Clock clock;
    private final Duration freshness;
    public EngineeringReadModel(Clock clock,Duration freshness){
        this.clock=Objects.requireNonNull(clock);this.freshness=Objects.requireNonNull(freshness);
        if(freshness.isNegative()||freshness.isZero())throw new IllegalArgumentException("FRESHNESS");
    }
    // Called only after durable CAS succeeds. Same revision/hash renews freshness, not history.
    synchronized void accept(Snapshot graph){
        var old=pair;String id=digest(SCHEMA,graph.revision(),graph.fingerprint());
        if(old.current!=null&&old.current.version.snapshot.equals(id)){
            var v=old.current.version;
            invalidated=false;pair=new Pair(new Entry(new Version(id,v.revision,v.contentHash,v.schemaHash,v.nodes,v.edges,clock.instant()),graph),old.previous);return;
        }
        var v=EngineeringGraph.version(EngineeringGraph.scope("local"),"",1,graph);
        var entry=new Entry(new Version(id,graph.revision(),graph.fingerprint(),v.catalogHash(),v.facts(),v.edges(),clock.instant()),graph);
        invalidated=false;
        pair=new Pair(entry,old.current!=null&&old.current.version.snapshot.equals(id)?old.previous:old.current);
    }
    boolean stale(Entry e){return invalidated||e==null||!e.version.observedAt.plus(freshness).isAfter(clock.instant());}
    public State state(){var p=pair;return new State(p.current==null?null:p.current.version,p.previous==null?null:p.previous.version,stale(p.current));}
    private Entry require(Pair p,String id){
        validateId(id);if(p.current!=null&&p.current.version.snapshot.equals(id))return p.current;
        if(p.previous!=null&&p.previous.version.snapshot.equals(id))return p.previous;
        throw new Fault("SNAPSHOT_NOT_AVAILABLE");
    }
    static void validateId(String id){if(id==null||!id.matches("[0-9a-f]{64}"))throw new Fault("INVALID_ID");}
    static void page(int offset,int size){if(offset<0||offset>LIMIT||size<1||size>MAX_PAGE)throw new Fault("PAGE_LIMIT");}
    private static long deadline(){return System.nanoTime()+Duration.ofSeconds(2).toNanos();}
    private static void check(long end){if(Thread.currentThread().isInterrupted()||System.nanoTime()-end>=0)throw new Fault("QUERY_TIMEOUT");}
    private static Node dto(Fact f){var e=f.evidence();return new Node(f.id(),f.kind(),f.confidence(),f.hash(),e==null?null:new EvidenceRef(e.pathHash(),e.blobHash(),e.firstLine(),e.lastLine(),e.extractorVersion()));}
    private static Link link(Edge e){return new Link(e.from(),e.to(),e.kind(),e.confidence(),e.evidence());}
    private static boolean category(Fact f,Category c){
        String k=f.kind().toUpperCase(Locale.ROOT);
        return switch(c){
            case ALL -> true;
            case SCHEMA -> k.startsWith("PG_")||k.startsWith("SQL_")||k.startsWith("EXPECTED_")||k.contains("JPA")||k.startsWith("DDL_");
            case MODULE -> k.contains("MODULE")||k.contains("ARTIFACT")||k.contains("POM");
            case DEPENDENCY -> k.contains("DEPENDEN")||k.contains("IMPORT");
            case SYMBOL -> k.startsWith("JAVA_")||k.startsWith("TS_")||k.startsWith("PYTHON_")||k.contains("SYMBOL");
        };
    }
    // Facts contain hashes, not plaintext names: exact ID or content hash, never regex/string search.
    public Page search(String snapshot,Category c,String hash,int offset,int size){
        page(offset,size);if(c==null)throw new Fault("INVALID_CATEGORY");if(hash!=null)validateId(hash);
        var e=require(pair,snapshot);long end=deadline();var selected=new TreeMap<String,Fact>();
        for(var f:e.graph.facts().values()){check(end);if(category(f,c)&&(hash==null||f.id().equals(hash)||f.hash().equals(hash)))selected.put(f.id(),f);}
        var out=new ArrayList<Node>();int i=0;
        for(var f:selected.values()){check(end);if(i++<offset)continue;if(out.size()==size)break;out.add(dto(f));}
        int next=offset+out.size();return new Page(e.version,List.copyOf(out),next<selected.size()?next:-1,stale(e)||e!=pair.current,true);
    }
    public Page evidence(String snapshot,String id){validateId(id);var e=require(pair,snapshot);var f=e.graph.facts().get(id);
        if(f==null)throw new Fault("FACT_NOT_AVAILABLE");return new Page(e.version,List.of(dto(f)),-1,stale(e)||e!=pair.current,true);}
    public ChangePage diff(String before,String after,int offset,int size){
        page(offset,size);var p=pair;var a=require(p,before);var b=require(p,after);long end=deadline();
        var result=EngineeringGraph.diffPage(a.graph,b.graph,offset,size);check(end);
        return new ChangePage(a.version,b.version,result.changes(),result.nextOffset(),result.total(),stale(a)||stale(b)||a!=p.current||b!=p.current,true);
    }
    public Impact impact(String snapshot,String root,int depth,int limit){
        validateId(root);if(depth<0||depth>MAX_DEPTH||limit<1||limit>MAX_VISITS)throw new Fault("IMPACT_LIMIT");
        var e=require(pair,snapshot);var graph=e.graph;var start=graph.facts().get(root);if(start==null)throw new Fault("FACT_NOT_AVAILABLE");
        long end=deadline();var incoming=new HashMap<String,List<Edge>>();
        for(var edge:graph.edges().values()){check(end);incoming.computeIfAbsent(edge.to(),k->new ArrayList<>()).add(edge);}
        for(var list:incoming.values()){check(end);list.sort(Comparator.comparing(Edge::id));}
        record Step(String id,List<Link> path,boolean candidate){}
        var queue=new ArrayDeque<Step>();var seen=new HashSet<String>();var paths=new ArrayList<Path>();var tests=new ArrayList<Node>();
        queue.add(new Step(root,List.of(),false));seen.add(root);boolean truncated=false;
        while(!queue.isEmpty()){
            check(end);var s=queue.remove();var f=graph.facts().get(s.id);var node=dto(f);
            paths.add(new Path(node,s.path,s.candidate));
            if(f.kind().toUpperCase(Locale.ROOT).contains("TEST")&&tests.size()<20)tests.add(node);
            for(var edge:incoming.getOrDefault(s.id,List.of())){
                check(end);if(seen.contains(edge.from()))continue;
                if(s.path.size()>=depth||seen.size()>=limit){truncated=true;continue;}
                var links=new ArrayList<>(s.path);links.add(link(edge));seen.add(edge.from());
                queue.add(new Step(edge.from(),List.copyOf(links),s.candidate||edge.confidence().contains("CANDIDATE")));
            }
        }
        return new Impact(e.version,List.copyOf(paths),List.copyOf(tests),truncated,stale(e)||e!=pair.current,true,"REACHABLE_TEST_FACTS_ONLY_NOT_COVERAGE_ATTRIBUTION");
    }
}
