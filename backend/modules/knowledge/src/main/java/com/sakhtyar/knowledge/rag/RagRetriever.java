package com.sakhtyar.knowledge.rag;

import java.time.Instant;
import java.time.LocalDate;
import java.util.*;
import static com.sakhtyar.knowledge.rag.RagEvidence.*;

/** Deterministic citation-only response: no model receives or executes source text. */
public final class RagRetriever {
    public static final int MAX_CANDIDATES = 500;
    public enum Status { EVIDENCE_FOR_REVIEW, CONFLICT_REVIEW_REQUIRED, NO_EVIDENCE, CAPACITY_EXCEEDED, INVALID_PROVENANCE }
    public record Hit(Citation citation, double retrievalScore) { }
    public record Conflict(Subject subject, int distinctLimits) { }
    public record Result(Status status, UUID releaseId, LocalDate effectiveDate, Instant observedAt,
                         String rankingVersion, String mode, int candidateCount, int matchedCount,
                         boolean truncated, boolean reviewRequired, String quoteTrust,
                         List<Hit> hits, List<Conflict> conflicts) {
        public Result { hits=List.copyOf(hits); conflicts=List.copyOf(conflicts); }
    }
    private RagRetriever() { }

    public static Result retrieve(RagRequest request, LocalDate date, Instant observedAt,
                                  List<Candidate> candidates, Runnable guard) {
        Objects.requireNonNull(request); Objects.requireNonNull(date); Objects.requireNonNull(observedAt);
        Objects.requireNonNull(candidates); Objects.requireNonNull(guard);
        guard.run();
        if (candidates.size()>MAX_CANDIDATES) return empty(Status.CAPACITY_EXCEEDED,request,date,observedAt,candidates.size());
        Map<Subject,Double> scores = PersianRagRanking.scores(request.question(), request.mode());
        if (scores.isEmpty()) return empty(Status.NO_EVIDENCE,request,date,observedAt,candidates.size());
        Map<UUID,Citation> eligible = new LinkedHashMap<>();
        try {
            for (Candidate candidate : candidates) {
                guard.run();
                Optional<Citation> citation = RagEvidence.admit(candidate,request,date,observedAt);
                if (citation.isEmpty()) continue;
                Citation c = citation.get();
                Citation prior = eligible.putIfAbsent(c.citationId(),c);
                if (prior!=null && !prior.equals(c)) return empty(Status.INVALID_PROVENANCE,request,date,observedAt,candidates.size());
            }
        } catch (IllegalStateException ex) {
            if (!"RAG_INVALID_PROVENANCE".equals(ex.getMessage())) throw ex;
            return empty(Status.INVALID_PROVENANCE,request,date,observedAt,candidates.size());
        }
        Map<UUID,Double> rankedScores=new HashMap<>();
        for(Citation c:eligible.values()) {
            guard.run();
            Double score=scores.get(c.subject());
            if(score!=null)rankedScores.put(c.citationId(),score);
        }
        return assemble(request,date,observedAt,candidates.size(),eligible,rankedScores,
                request.mode().name(),PersianRagRanking.VERSION,guard);
    }

    /** Common evidence assembly for lexical and synthetic vector evaluation. */
    static Result assemble(RagRequest request,LocalDate date,Instant observedAt,int candidateCount,
                           Map<UUID,Citation> eligible,Map<UUID,Double> scores,String mode,String version,Runnable guard) {
        List<Hit> ranked=new ArrayList<>();
        Set<Subject> selected=EnumSet.noneOf(Subject.class);
        for(var e:scores.entrySet()) {
            guard.run();
            Citation c=eligible.get(e.getKey());
            if(c==null || e.getValue()==null || !Double.isFinite(e.getValue()) || e.getValue()<=0 || e.getValue()>1)
                throw RagEvidence.invalid();
            ranked.add(new Hit(c,e.getValue()));selected.add(c.subject());
        }
        // Conflicts are evaluated over all eligible rules for the selected subjects, not only the top-k/vector threshold.
        Map<Subject,Set<String>> limits=new EnumMap<>(Subject.class);
        for(Citation c:eligible.values()) {
            guard.run();
            if(selected.contains(c.subject())) limits.computeIfAbsent(c.subject(),k->new HashSet<>())
                .add(c.operator()+":"+c.unit()+":"+c.value().stripTrailingZeros().toPlainString());
        }
        ranked.sort(Comparator.comparingDouble(Hit::retrievalScore).reversed().thenComparing(h->h.citation().citationId()));
        List<Conflict> conflicts=limits.entrySet().stream().filter(e->e.getValue().size()>1)
                .map(e->new Conflict(e.getKey(),e.getValue().size())).toList();
        List<Hit> top=List.copyOf(ranked.subList(0,Math.min(request.topK(),ranked.size())));
        validateCitations(eligible,top);guard.run();
        Status status=ranked.isEmpty()?Status.NO_EVIDENCE:conflicts.isEmpty()?Status.EVIDENCE_FOR_REVIEW:Status.CONFLICT_REVIEW_REQUIRED;
        return new Result(status,request.releaseId(),date,observedAt,version,mode,candidateCount,ranked.size(),
                ranked.size()>top.size(),true,"UNTRUSTED_SOURCE_NODE_TEXT",top,conflicts);
    }
    /** A citation must be the exact projected source, not a model-provided ID or modified quote. */
    static void validateCitations(Map<UUID,Citation> eligible,List<Hit> hits) {
        if (hits==null || hits.size()>RagRequest.MAX_TOP_K) throw RagEvidence.invalid();
        Set<UUID> seen = new HashSet<>();
        for (Hit hit : hits) {
            if (hit==null || hit.citation()==null || !Double.isFinite(hit.retrievalScore())
                    || hit.retrievalScore()<=0 || hit.retrievalScore()>1) throw RagEvidence.invalid();
            Citation c=hit.citation();
            if (!seen.add(c.citationId()) || !c.equals(eligible.get(c.citationId())) || !RagEvidence.hash(c.quote()).equals(c.quoteSha256()))
                throw RagEvidence.invalid();
        }
    }
    private static Result empty(Status status,RagRequest q,LocalDate d,Instant at,int count) {
        return new Result(status,q.releaseId(),d,at,PersianRagRanking.VERSION,q.mode().name(),count,0,false,true,
                "UNTRUSTED_SOURCE_NODE_TEXT",List.of(),List.of());
    }
}
