package com.sakhtyar.ukg.auto;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;

/** Immutable, private draft metadata; no publication API. */
public final class DraftGraph {
    private DraftGraph() {}
    public static final String VERSION = "ukg03-auto02/1";
    public static final int LIMIT = 400_000;
    public record Evidence(String pathHash,String blobHash,int firstLine,int lastLine,String extractorVersion) {
        public Evidence {
            token(pathHash);token(blobHash);label(extractorVersion);
            if(firstLine<0||lastLine<firstLine)throw new IllegalArgumentException("EVIDENCE_LINES");
        }
    }
    public record Fact(String id, String kind, String hash, String provenance, String confidence, Evidence evidence) {
        public Fact(String id,String kind,String hash,String provenance,String confidence){this(id,kind,hash,provenance,confidence,null);}
        public Fact { token(id); token(hash); label(kind); label(provenance); label(confidence); }
        String fingerprint(){
            if(evidence==null)return digest(id,kind,hash,provenance,confidence);
            return digest(id,kind,hash,provenance,confidence,evidence.pathHash(),evidence.blobHash(),
                    Integer.toString(evidence.firstLine()),Integer.toString(evidence.lastLine()),evidence.extractorVersion());
        }
    }
    public record Edge(String from, String to, String kind, String confidence,List<String> evidence) {
        public Edge(String from,String to,String kind,String confidence){this(from,to,kind,confidence,List.of());}
        public Edge {
            token(from); token(to); label(kind); label(confidence);
            evidence=List.copyOf(evidence);
            if(evidence.size()>16||!evidence.equals(new ArrayList<>(new TreeSet<>(evidence))))throw new IllegalArgumentException("EDGE_EVIDENCE");
            evidence.forEach(DraftGraph::token);
        }
        public String id() { return digest("edge", from, to, kind, confidence); }
        String fingerprint(){return evidence.isEmpty()?id():digest(id(),String.join(",",evidence));}
    }
    public record Snapshot(String revision, Map<String, Fact> facts, Map<String, Edge> edges, String fingerprint) {
        public Snapshot {
            if (!revision.matches("[0-9a-f]{40,64}")) throw new IllegalArgumentException("BAD_REVISION");
            facts = Map.copyOf(facts); edges = Map.copyOf(edges);
            if ((long) facts.size()+edges.size()>LIMIT) throw new IllegalArgumentException("GRAPH_LIMIT");
            for (var entry : facts.entrySet()) if (!entry.getKey().equals(entry.getValue().id())) throw new IllegalArgumentException("FACT_ID");
            for (var entry : edges.entrySet()) { var e=entry.getValue();
                if (!entry.getKey().equals(e.id()) || !facts.containsKey(e.from()) || !facts.containsKey(e.to())) throw new IllegalArgumentException("EDGE_INTEGRITY");
            }
            String actual=hashGraph(facts, edges);
            if (!actual.equals(fingerprint)) throw new IllegalArgumentException("GRAPH_HASH");
        }
        public static Snapshot of(String revision, Map<String,Fact> f, Map<String,Edge> e) {return new Snapshot(revision,f,e,hashGraph(f,e));}
    }
    public record Delta(Set<String> added,Set<String> modified,Set<String> removed,Set<String> edgesAdded,Set<String> edgesRemoved) {
        public boolean empty(){return added.isEmpty()&&modified.isEmpty()&&removed.isEmpty()&&edgesAdded.isEmpty()&&edgesRemoved.isEmpty();}
    }
    static void token(String s){if(s==null||!s.matches("[0-9a-f]{64}"))throw new IllegalArgumentException("HASH_TOKEN");}
    static void label(String s){if(s==null||!s.matches("[A-Za-z0-9_.:/-]{1,120}"))throw new IllegalArgumentException("LABEL_TOKEN");}
    public static String digest(String... fields){
        try {
            var md=MessageDigest.getInstance("SHA-256");
            for(var f:fields){byte[] b=f.getBytes(StandardCharsets.UTF_8);md.update(java.nio.ByteBuffer.allocate(4).putInt(b.length).array());md.update(b);}
            return HexFormat.of().formatHex(md.digest());
        }catch(java.security.NoSuchAlgorithmException e){throw new IllegalStateException(e);}
    }
    public static String byteHash(byte[] b) {
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b));}
        catch(java.security.NoSuchAlgorithmException e){throw new IllegalStateException(e);}
    }
    static String hashGraph(Map<String,Fact> fs, Map<String,Edge> es){
        try {
            var md=MessageDigest.getInstance("SHA-256");
            md.update(VERSION.getBytes(StandardCharsets.UTF_8));
            new TreeMap<>(fs).forEach((k,v)->md.update(v.fingerprint().getBytes(StandardCharsets.US_ASCII)));
            new TreeMap<>(es).forEach((k,v)->md.update(v.fingerprint().getBytes(StandardCharsets.US_ASCII)));
            return HexFormat.of().formatHex(md.digest());
        }catch(java.security.NoSuchAlgorithmException e){throw new IllegalStateException(e);}
    }
    static Set<String> minus(Set<String> a,Set<String> b){var r=new TreeSet<>(a);r.removeAll(b);return Set.copyOf(r);}
    public static Delta diff(Snapshot old,Snapshot next){
        if(old==null)return new Delta(Set.copyOf(next.facts.keySet()),Set.of(),Set.of(),Set.copyOf(next.edges.keySet()),Set.of());
        var changed=new TreeSet<String>();
        next.facts.forEach((id,f)->{if(old.facts.containsKey(id)&&!old.facts.get(id).equals(f))changed.add(id);});
        var ea=new TreeSet<>(minus(next.edges.keySet(),old.edges.keySet()));var er=new TreeSet<>(minus(old.edges.keySet(),next.edges.keySet()));
        next.edges.forEach((id,e)->{if(old.edges.containsKey(id)&&!old.edges.get(id).equals(e)){ea.add(id);er.add(id);}});
        return new Delta(minus(next.facts.keySet(),old.facts.keySet()),Set.copyOf(changed),minus(old.facts.keySet(),next.facts.keySet()),Set.copyOf(ea),Set.copyOf(er));
    }
    /** Apply only explicit validated changes. New graph must reproduce the full fingerprint. */
    public static Snapshot apply(Snapshot old,Snapshot next,Delta d){
        if(old==null)return next;
        var f=new HashMap<>(old.facts);var e=new HashMap<>(old.edges);
        d.removed.forEach(f::remove);d.edgesRemoved.forEach(e::remove);
        d.added.forEach(id->f.put(id,next.facts.get(id)));d.modified.forEach(id->f.put(id,next.facts.get(id)));
        d.edgesAdded.forEach(id->e.put(id,next.edges.get(id)));
        var result=Snapshot.of(next.revision,f,e);
        if(!result.fingerprint.equals(next.fingerprint))throw new IllegalStateException("DELTA_MISMATCH");
        return result;
    }
    public record Impact(String id,int depth,String via,boolean candidate){}
    /** Inbound dependency impact; deterministic, bounded and cycle-safe; never runtime certainty. */
    public static List<Impact> impact(Snapshot graph,Set<String> roots,int maxDepth,int maxNodes){
        if(maxDepth<0||maxDepth>32||maxNodes<1||maxNodes>10000||roots.size()>maxNodes)throw new IllegalArgumentException("IMPACT_LIMIT");
        var incoming=new HashMap<String,List<Edge>>();
        graph.edges.values().forEach(e->incoming.computeIfAbsent(e.to(),k->new ArrayList<>()).add(e));
        incoming.values().forEach(l->l.sort(Comparator.comparing(Edge::id)));
        var q=new ArrayDeque<Impact>(); var seen=new HashSet<String>();var out=new ArrayList<Impact>();
        new TreeSet<>(roots).forEach(id->{if(graph.facts.containsKey(id)){q.add(new Impact(id,0,"ROOT",false));seen.add(id);}});
        while(!q.isEmpty()){var x=q.remove();out.add(x);if(x.depth>=maxDepth)continue;
            for(var e:incoming.getOrDefault(x.id,List.of())){
                if(seen.contains(e.from()))continue;
                if(seen.size()>=maxNodes)throw new IllegalStateException("IMPACT_TRUNCATED");
                seen.add(e.from());q.add(new Impact(e.from(),x.depth+1,e.id(),x.candidate||!e.confidence.equals("CATALOG_OBSERVED")));
            }
        }
        return List.copyOf(out);
    }
    public interface Store {
        default void begin(long fence) {}
        default void begin(long fence,java.time.Duration budget){begin(fence);}
        Snapshot current();
        boolean compareAndSet(Snapshot expected,Snapshot next);
        default void end() {}
    }
    /** Phase-03 placeholder, process memory only. */
    public static final class MemoryStore implements Store{
        private final AtomicReference<Snapshot> value=new AtomicReference<>();
        public Snapshot current(){return value.get();}
        public boolean compareAndSet(Snapshot expected,Snapshot next){return value.compareAndSet(expected,next);}
    }
}
