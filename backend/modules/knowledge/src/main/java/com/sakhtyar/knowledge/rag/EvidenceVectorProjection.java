package com.sakhtyar.knowledge.rag;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;
import static com.sakhtyar.knowledge.rag.RagEvidence.*;

/**
 * Pure, immutable, scoped vector generation and retrieval. No transport, model call, persistent
 * storage or Spring bean. Only the synthetic offline EmbeddingPort test drives it in AI-06.
 * Production integration requires an independently approved policy-aware provider and pgvector lifecycle.
 */
final class EvidenceVectorProjection {
    static final String VERSION="AI06-COSINE-RRF-1";
    enum Mode { VECTOR, HYBRID }
    record ModelRevision(String provider,String model,String revisionSha256,int dimension) {
        ModelRevision {
            if(provider==null || !provider.matches("[A-Za-z0-9_.-]{1,64}") || model==null
                    || !model.matches("[A-Za-z0-9_./:-]{1,120}") || !sha(revisionSha256)
                    || dimension<2 || dimension>4096)throw invalid("MODEL");
        }
    }
    record Scope(UUID releaseId,String country,String city,String district,LocalDate effectiveDate) {
        static Scope of(RagRequest q,LocalDate date){return new Scope(q.releaseId(),q.country(),q.city(),q.district(),date);}
    }
    record Input(UUID citationId,String text,String textSha256) { }
    record EmbeddedInput(UUID citationId,String textSha256,List<Float> vector) {
        EmbeddedInput { if(vector==null || vector.size()>4096 || vector.stream().anyMatch(Objects::isNull))throw invalid("SHAPE");vector=List.copyOf(vector); }
    }
    record QueryEmbedding(ModelRevision model,String querySha256,List<Float> vector) {
        QueryEmbedding { if(vector==null || vector.size()>4096 || vector.stream().anyMatch(Objects::isNull))throw invalid("SHAPE");vector=List.copyOf(vector); }
    }
    static final class Plan {
        private final Scope scope;
        private final Map<UUID,Citation> evidence;
        private final List<Input> inputs;
        private final String fingerprint;
        private final int candidateCount;
        private final Instant observedAt;
        private Plan(Scope scope,Map<UUID,Citation> evidence,List<Input> inputs,String fingerprint,int count,Instant observedAt){
            this.scope=scope;this.evidence=Collections.unmodifiableMap(new LinkedHashMap<>(evidence));
            this.inputs=List.copyOf(inputs);this.fingerprint=fingerprint;this.candidateCount=count;this.observedAt=observedAt;
        }
        List<Input> inputs(){return inputs;}
        String fingerprint(){return fingerprint;}
    }
    static final class Generation {
        private final Plan plan;
        private final ModelRevision model;
        private final Map<UUID,double[]> vectors; // private deep copies; never exported to callers
        private final String generationId;
        private Generation(Plan plan,ModelRevision model,Map<UUID,double[]> vectors,String generationId){
            this.plan=plan;this.model=model;this.vectors=Map.copyOf(vectors);this.generationId=generationId;
        }
        String generationId(){return generationId;}
        int size(){return vectors.size();}
        ModelRevision model(){return model;}
    }
    private EvidenceVectorProjection() { }

    /** Scope and lifecycle are checked before embedding input is constructed. */
    static Plan prepare(RagRequest q,LocalDate date,Instant observedAt,List<Candidate> rows,Runnable guard) {
        Objects.requireNonNull(guard);Objects.requireNonNull(q);Objects.requireNonNull(date);Objects.requireNonNull(observedAt);guard.run();
        if(rows==null || rows.size()>RagRetriever.MAX_CANDIDATES)throw invalid("CAPACITY");
        Map<UUID,Citation> eligible=new TreeMap<>();
        for(Candidate row:rows){
            guard.run();var c=RagEvidence.admit(row,q,date,observedAt);if(c.isEmpty())continue;
            Citation value=c.get();Citation old=eligible.putIfAbsent(value.citationId(),value);
            if(old!=null&&!old.equals(value))throw invalid("DUPLICATE");
        }
        List<Input> inputs=new ArrayList<>();
        StringBuilder fingerprint=new StringBuilder();
        for(Citation c:eligible.values()){
            guard.run();
            // Derived search text only. Source text stays untouched in the citation.
            String normalized=c.subject().name()+" "+PersianRagRanking.normalize(c.quote());
            if(normalized.length()>8192)throw invalid("INPUT_BOUND");
            String digest=hash(normalized);
            inputs.add(new Input(c.citationId(),normalized,digest));
            // Exact citation equality is also enforced at retrieval; digest is diagnostic, not authorization.
            String item=c.toString();fingerprint.append(item.length()).append(':').append(item).append(digest);
        }
        guard.run();return new Plan(Scope.of(q,date),eligible,inputs,hash(fingerprint.toString()),rows.size(),observedAt);
    }
    /** All-or-nothing publication of an immutable generation; no partially embedded corpus. */
    static Generation build(Plan plan,ModelRevision model,List<EmbeddedInput> batch,Runnable guard){
        Objects.requireNonNull(plan);Objects.requireNonNull(model);Objects.requireNonNull(guard);guard.run();
        if(batch==null || batch.size()!=plan.inputs.size())throw invalid("BATCH_COUNT");
        Map<UUID,double[]> vectors=new LinkedHashMap<>();
        ByteBuffer bytes=ByteBuffer.allocate(Long.BYTES);
        MessageDigest digest;
        try{digest=MessageDigest.getInstance("SHA-256");}catch(java.security.NoSuchAlgorithmException e){throw invalid("HASH");}
        digest.update((VERSION+"|"+plan.scope+"|"+plan.fingerprint+"|"+model).getBytes(StandardCharsets.UTF_8));
        for(int i=0;i<batch.size();i++){
            guard.run();Input expected=plan.inputs.get(i);EmbeddedInput actual=batch.get(i);
            if(actual==null || !expected.citationId().equals(actual.citationId()) || !expected.textSha256().equals(actual.textSha256()))throw invalid("BATCH_BINDING");
            double[] v=normalize(actual.vector(),model.dimension());
            if(vectors.put(expected.citationId(),v)!=null)throw invalid("DUPLICATE");
            for(double d:v){bytes.clear();bytes.putLong(Double.doubleToLongBits(d));digest.update(bytes.array());}
        }
        guard.run();return new Generation(plan,model,vectors,HexFormat.of().formatHex(digest.digest()));
    }
    static String queryDigest(RagRequest request){return hash(PersianRagRanking.normalize(request.question()));}

    /** A fresh admitted plan is mandatory on every lookup; no reuse after release, date or source change. */
    static RagRetriever.Result search(Generation g,Plan fresh,RagRequest request,LocalDate date,Instant observedAt,
                                      QueryEmbedding query,Mode mode,double threshold,Runnable guard){
        Objects.requireNonNull(g);Objects.requireNonNull(fresh);Objects.requireNonNull(query);Objects.requireNonNull(mode);guard.run();
        if(!Objects.equals(fresh.observedAt,observedAt)||!g.plan.scope.equals(fresh.scope)||!fresh.scope.equals(Scope.of(request,date))
                ||!g.plan.fingerprint.equals(fresh.fingerprint)||!g.plan.evidence.equals(fresh.evidence))throw invalid("STALE_GENERATION");
        if(!g.model.equals(query.model())||!queryDigest(request).equals(query.querySha256()))throw invalid("QUERY_BINDING");
        if(!Double.isFinite(threshold)||threshold<0.5||threshold>1)throw invalid("THRESHOLD");
        double[] q=normalize(query.vector(),g.model.dimension());
        Map<UUID,Double> cosine=new HashMap<>();
        for(var entry:g.vectors.entrySet()){
            guard.run();double dot=0;double[] v=entry.getValue();for(int i=0;i<q.length;i++)dot+=q[i]*v[i];
            dot=Math.max(-1,Math.min(1,dot));if(dot>=threshold)cosine.put(entry.getKey(),dot);
        }
        Map<UUID,Double> scores=cosine;
        if(mode==Mode.HYBRID){
            var lexical=PersianRagRanking.scores(request.question(),RagRequest.Mode.LEXICAL);
            Map<UUID,Double> lex=new HashMap<>();for(Citation c:fresh.evidence.values())if(lexical.containsKey(c.subject()))lex.put(c.citationId(),lexical.get(c.subject()));
            scores=new HashMap<>();fuse(scores,cosine);fuse(scores,lex);
        }
        return RagRetriever.assemble(request,date,observedAt,fresh.candidateCount,fresh.evidence,scores,
                "SEMANTIC_"+mode.name(),VERSION,guard);
    }
    private static void fuse(Map<UUID,Double> merged,Map<UUID,Double> ranked){
        var ordered=ranked.entrySet().stream().sorted(Map.Entry.<UUID,Double>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey())).toList();
        for(int i=0;i<ordered.size();i++)merged.merge(ordered.get(i).getKey(),30.5/(61+i),Double::sum);
    }
    private static double[] normalize(List<Float> vector,int dimension){
        if(vector==null||vector.size()!=dimension)throw invalid("DIMENSION");
        double[] result=new double[dimension];double norm=0;
        for(int i=0;i<dimension;i++){Float f=vector.get(i);if(f==null||!Float.isFinite(f))throw invalid("NONFINITE");result[i]=f;norm+=result[i]*result[i];}
        if(!Double.isFinite(norm)||norm<=0)throw invalid("ZERO_NORM");norm=Math.sqrt(norm);
        for(int i=0;i<dimension;i++)result[i]/=norm;return result;
    }
    private static IllegalArgumentException invalid(String code){return new IllegalArgumentException("RAG_VECTOR_"+code);}
}
