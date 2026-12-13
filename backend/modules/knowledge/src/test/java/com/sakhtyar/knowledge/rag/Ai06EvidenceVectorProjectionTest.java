package com.sakhtyar.knowledge.rag;

import com.sakhtyar.airuntime.api.EmbeddingPort;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static com.sakhtyar.knowledge.rag.RagTestFixture.*;
import static com.sakhtyar.knowledge.rag.RagEvidence.*;
import static com.sakhtyar.knowledge.rag.EvidenceVectorProjection.*;

/** Synthetic-only end-to-end harness for the existing runtime port; never registered as a Spring bean. */
class Ai06EvidenceVectorProjectionTest {
    private static final ModelRevision MODEL=new ModelRevision("synthetic","fixture-model",HASH,6);
    private static final Runnable GUARD=()->{};
    private static final class FakeEmbedding implements EmbeddingPort {
        final List<String> seen=new ArrayList<>();
        int calls;
        @Override public List<List<Float>> embed(List<String> texts){calls++;seen.addAll(texts);return texts.stream().map(FakeEmbedding::vector).toList();}
        static List<Float> vector(String text){
            // Fixed test fixture, NOT semantic model quality. Known labels use orthogonal vectors.
            int index=0;
            for(Subject s:Subject.values())if(text.startsWith(s.name()+" "))index=s.ordinal();
            if(text.contains("سطح اشغال"))index=Subject.MAX_COVERAGE_PERCENT.ordinal();
            if(text.contains("تراکم"))index=Subject.MAX_FAR.ordinal();
            if(text.contains("ارتفاع"))index=Subject.MAX_HEIGHT.ordinal();
            if(text.contains("عرض گذر"))index=Subject.MIN_PASSAGE_WIDTH.ordinal();
            if(text.contains("بر ملک"))index=Subject.MIN_FRONTAGE.ordinal();
            List<Float> v=new ArrayList<>(Collections.nCopies(6,0f));v.set(index,1f);return List.copyOf(v);
        }
    }
    static Plan plan(RagRequest q,Candidate... rows){return prepare(q,DATE,NOW,List.of(rows),GUARD);}
    static List<EmbeddedInput> batch(Plan p,EmbeddingPort port){var vectors=port.embed(p.inputs().stream().map(Input::text).toList());List<EmbeddedInput> b=new ArrayList<>();for(int i=0;i<p.inputs().size();i++){Input input=p.inputs().get(i);b.add(new EmbeddedInput(input.citationId(),input.textSha256(),vectors.get(i)));}return b;}
    static Generation generation(Plan p){return build(p,MODEL,batch(p,new FakeEmbedding()),GUARD);}
    static QueryEmbedding query(RagRequest q,ModelRevision m,List<Float> v){return new QueryEmbedding(m,queryDigest(q),v);}
    static RagRetriever.Result lookup(Generation g,Plan p,RagRequest q,QueryEmbedding v,Mode mode){return search(g,p,q,DATE,NOW,v,mode,0.65,GUARD);}
    @Test void syntheticPublishedEmbeddingRetrievalCitationE2e(){var q=request("چند طبقه میشه ساخت؟");Candidate c=floors();Candidate other=candidate(12,Subject.MAX_COVERAGE_PERCENT,"60");var p=plan(q,c,other);FakeEmbedding fake=new FakeEmbedding();var g=build(p,MODEL,batch(p,fake),GUARD);var qv=query(q,MODEL,fake.embed(List.of(PersianRagRanking.normalize(q.question()))).getFirst());var result=lookup(g,plan(q,c,other),q,qv,Mode.VECTOR);equal(1,result.hits().size());equal(c.ruleId(),result.hits().getFirst().citation().citationId());equal(c.source().text(),result.hits().getFirst().citation().quote());equal(2,fake.calls);}
    @Test void filterBeforeEmbedding(){var q=request("طبقه");var valid=floors();var forbidden=candidate(99,Subject.MAX_FLOORS,"999");var wrong=withReview(forbidden,scope(forbidden.review(),"IR","شهر دیگر","منطقه 1"));var draft=lifecycle(forbidden,RELEASE,"DRAFT","PUBLISHED",true);var p=plan(q,valid,wrong,draft);FakeEmbedding port=new FakeEmbedding();build(p,MODEL,batch(p,port),GUARD);equal(1,p.inputs().size());equal(valid.ruleId(),p.inputs().getFirst().citationId());equal(1,port.seen.size());}
    @Test void exactRebuildIsDeterministic(){var q=request("طبقه");var a=floors();var b=candidate(12,Subject.MAX_COVERAGE_PERCENT,"60");equal(generation(plan(q,a,b)).generationId(),generation(plan(q,b,a,a)).generationId());}
    @Test void newModelRevisionCreatesNewGeneration(){var p=plan(request("طبقه"),floors());var b=batch(p,new FakeEmbedding());var a=build(p,MODEL,b,GUARD);var changed=build(p,new ModelRevision("synthetic","fixture-model",HASH2,6),b,GUARD);check(!a.generationId().equals(changed.generationId()));}
    @Test void incompatibleModelRevisionRejected(){var q=request("طبقه");var p=plan(q,floors());var g=generation(p);var m=new ModelRevision("synthetic","fixture-model",HASH2,6);throwsType(IllegalArgumentException.class,()->lookup(g,p,q,query(q,m,FakeEmbedding.vector(q.question())),Mode.VECTOR));}
    @Test void embeddingDimensionMismatch(){var p=plan(request("طبقه"),floors());var i=p.inputs().getFirst();throwsType(IllegalArgumentException.class,()->build(p,MODEL,List.of(new EmbeddedInput(i.citationId(),i.textSha256(),List.of(1f,0f))),GUARD));}
    @Test void nonFiniteAndZeroRejected(){var p=plan(request("طبقه"),floors());var i=p.inputs().getFirst();for(var v:List.of(List.of(Float.NaN,0f,0f,0f,0f,0f),List.of(Float.POSITIVE_INFINITY,0f,0f,0f,0f,0f),Collections.nCopies(6,0f)))throwsType(IllegalArgumentException.class,()->build(p,MODEL,List.of(new EmbeddedInput(i.citationId(),i.textSha256(),v)),GUARD));}
    @Test void wrongBatchCountRejected(){var p=plan(request("طبقه"),floors());throwsType(IllegalArgumentException.class,()->build(p,MODEL,List.of(),GUARD));}
    @Test void wrongBatchCitationRejected(){var p=plan(request("طبقه"),floors());var i=p.inputs().getFirst();throwsType(IllegalArgumentException.class,()->build(p,MODEL,List.of(new EmbeddedInput(id(99),i.textSha256(),FakeEmbedding.vector(i.text()))),GUARD));}
    @Test void wrongBatchContentHashRejected(){var p=plan(request("طبقه"),floors());var i=p.inputs().getFirst();throwsType(IllegalArgumentException.class,()->build(p,MODEL,List.of(new EmbeddedInput(i.citationId(),HASH2,FakeEmbedding.vector(i.text()))),GUARD));}
    @Test void revokeRequiresNewGeneration(){var q=request("طبقه");var p=plan(q,floors());var g=generation(p);var revoked=plan(q,lifecycle(floors(),RELEASE,"REVOKED","PUBLISHED",true));throwsType(IllegalArgumentException.class,()->lookup(g,revoked,q,query(q,MODEL,FakeEmbedding.vector(q.question())),Mode.VECTOR));}
    @Test void changedQuoteRequiresNewGeneration(){var q=request("طبقه");var c=floors();var s=c.source();var p=plan(q,c);var g=generation(p);var fresh=plan(q,withSource(c,proof(s,s.documentId(),HASH,2,2,"new text")));throwsType(IllegalArgumentException.class,()->lookup(g,fresh,q,query(q,MODEL,FakeEmbedding.vector(q.question())),Mode.VECTOR));}
    @Test void scopeChangeRequiresNewGeneration(){var q=request("طبقه");var p=plan(q,floors());var other=new RagRequest(RELEASE,"IR","شهر آزمون","منطقه 2","طبقه",5,null);var fresh=plan(other,floors());throwsType(IllegalArgumentException.class,()->lookup(generation(p),fresh,other,query(other,MODEL,FakeEmbedding.vector(other.question())),Mode.VECTOR));}
    @Test void dateChangeRequiresNewGeneration(){var q=request("طبقه");var p=plan(q,floors());var next=prepare(q,DATE.plusDays(1),NOW.plusSeconds(86400),List.of(floors()),GUARD);throwsType(IllegalArgumentException.class,()->search(generation(p),next,q,DATE.plusDays(1),NOW.plusSeconds(86400),query(q,MODEL,FakeEmbedding.vector(q.question())),Mode.VECTOR,0.65,GUARD));}
    @Test void queryHashCannotBeReusedForDifferentQuestion(){var q=request("طبقه");var p=plan(q,floors());var v=query(request("ارتفاع"),MODEL,FakeEmbedding.vector("ارتفاع"));throwsType(IllegalArgumentException.class,()->lookup(generation(p),p,q,v,Mode.VECTOR));}
    @Test void vectorAndLexicalFusionPreserveCitationIdentity(){var q=request("طبقه و سطح اشغال");var a=floors();var b=candidate(12,Subject.MAX_COVERAGE_PERCENT,"60");var p=plan(q,a,b);var r=lookup(generation(p),p,q,query(q,MODEL,FakeEmbedding.vector("سطح اشغال")),Mode.HYBRID);equal(Set.of(a.ruleId(),b.ruleId()),new HashSet<>(r.hits().stream().map(h->h.citation().citationId()).toList()));check(r.hits().getFirst().retrievalScore()<=1);}
    @Test void conflictNotHiddenByVectorThreshold(){var q=new RagRequest(RELEASE,"IR","شهر آزمون","منطقه 1","طبقه",1,null);var a=floors();var b=candidate(12,Subject.MAX_FLOORS,"5");var p=plan(q,a,b);var input=p.inputs().get(0);var input2=p.inputs().get(1);var g=build(p,MODEL,List.of(new EmbeddedInput(input.citationId(),input.textSha256(),List.of(1f,0f,0f,0f,0f,0f)),new EmbeddedInput(input2.citationId(),input2.textSha256(),List.of(0f,1f,0f,0f,0f,0f))),GUARD);var r=lookup(g,p,q,query(q,MODEL,List.of(1f,0f,0f,0f,0f,0f)),Mode.VECTOR);equal(RagRetriever.Status.CONFLICT_REVIEW_REQUIRED,r.status());equal(2,r.conflicts().getFirst().distinctLimits());}
    @Test void noVectorAboveThresholdAbstains(){var q=request("ارتفاع");var p=plan(q,floors());var r=lookup(generation(p),p,q,query(q,MODEL,FakeEmbedding.vector("ارتفاع")),Mode.VECTOR);equal(RagRetriever.Status.NO_EVIDENCE,r.status());}
    /** A second reproducible fixture, independent of expected labels: hashed Persian character grams. */
    private static final class HashingFixtureEmbedding implements EmbeddingPort {
        @Override public List<List<Float>> embed(List<String> texts){return texts.stream().map(HashingFixtureEmbedding::encode).toList();}
        static List<Float> encode(String text){
            String normalized=PersianRagRanking.normalize(text).replaceAll("[A-Za-z0-9 ]+"," ").strip();
            float[] features=new float[256];
            for(String token:normalized.split(" +")){
                if(token.length()<2)continue;
                String marked="^"+token+"$";
                for(int n=2;n<=3;n++)for(int i=0;i+n<=marked.length();i++)features[Math.floorMod(marked.substring(i,i+n).hashCode(),255)]++;
            }
            boolean any=false;for(float f:features)if(f!=0)any=true;if(!any)features[255]=1;
            List<Float> result=new ArrayList<>(features.length);for(float f:features)result.add(f);return List.copyOf(result);
        }
    }
    @Test void compareSyntheticVectorAndFusionOnSameDataset(){
        var model=new ModelRevision("synthetic","char-hash-fixture",HASH2,256);
        EmbeddingPort port=new HashingFixtureEmbedding();
        Map<Subject,String> phrases=Map.of(Subject.MAX_FLOORS,"طبقه طبقات تعداد طبقات",Subject.MAX_FAR,"تراکم ساختمانی ضریب تراکم",Subject.MAX_COVERAGE_PERCENT,"سطح اشغال درصد اشغال",Subject.MIN_PASSAGE_WIDTH,"عرض گذر عرض معبر عرض کوچه",Subject.MIN_FRONTAGE,"بر ملک بر زمین عرض ملک",Subject.MAX_HEIGHT,"ارتفاع مجاز ساختمان ارتفاع بنا");
        List<Candidate> corpus=new ArrayList<>();int n=11;
        for(Subject subject:Subject.values()){var c=candidate(n++,subject,"4");var src=c.source();corpus.add(withSource(c,proof(src,src.documentId(),HASH,2,2,phrases.get(subject))));}
        var bad=candidate(91,Subject.MAX_FLOORS,"999");corpus.add(withReview(bad,scope(bad.review(),"IR","شهر دیگر","منطقه 1")));corpus.add(lifecycle(candidate(92,Subject.MAX_FLOORS,"999"),RELEASE,"DRAFT","PUBLISHED",true));
        Map<UUID,Candidate> byId=new HashMap<>();corpus.forEach(c->byId.put(c.ruleId(),c));
        for(Mode mode:Mode.values()){
            int expected=0,returned=0,tp=0,negative=0,abstained=0,correct=0;List<Long> times=new ArrayList<>();
            for(var example:Ai06RagBenchmarkTest.dataset()){
                var q=new RagRequest(example.otherRelease()?id(999):RELEASE,"IR","شهر آزمون",example.otherDistrict()?"منطقه 2":"منطقه 1",example.question(),3,null);
                long start=System.nanoTime();var p=prepare(q,DATE,NOW,corpus,GUARD);var g=build(p,model,batch(p,port),GUARD);
                var result=search(g,prepare(q,DATE,NOW,corpus,GUARD),q,DATE,NOW,query(q,model,port.embed(List.of(PersianRagRanking.normalize(q.question()))).getFirst()),mode,0.50,GUARD);
                times.add(System.nanoTime()-start);expected+=example.relevant().size();returned+=result.hits().size();if(example.relevant().isEmpty()){negative++;if(result.hits().isEmpty())abstained++;}
                Set<Subject> seen=new HashSet<>();for(var hit:result.hits()){
                    Citation c=hit.citation();check(c.citationId().getLeastSignificantBits()<90);if(example.relevant().contains(c.subject())&&seen.add(c.subject()))tp++;
                    if(byId.get(c.citationId()).source().text().equals(c.quote())&&hash(c.quote()).equals(c.quoteSha256()))correct++;
                }
                if(example.otherDistrict()||example.otherRelease())check(result.hits().isEmpty());
            }
            times.sort(Long::compare);System.out.printf(Locale.ROOT,"AI06_VECTOR_FIXTURE mode=%s examples=%d relevant=%d retrieved=%d tp=%d recall@3=%.4f precision_returned@3=%.4f fixed_precision@3=%.4f citation=%d/%d abstention=%d/%d median_ms_with_rebuild=%.3f real_provider_calls=0%n",mode,Ai06RagBenchmarkTest.dataset().size(),expected,returned,tp,(double)tp/expected,returned==0?0:(double)tp/returned,(double)tp/(3*Ai06RagBenchmarkTest.dataset().size()),correct,returned,abstained,negative,times.get(times.size()/2)/1e6);
            equal(returned,correct);check(returned>0); // Quality is measured, not declared acceptable for a real model.
        }
    }

}
