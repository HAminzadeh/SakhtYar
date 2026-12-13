package com.sakhtyar.knowledge.rag;

import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import static com.sakhtyar.knowledge.rag.RagEvidence.*;

/** Synthetic evidence only: none of these numbers is a real legal requirement. */
final class RagTestFixture {
    static final UUID RELEASE=UUID.fromString("00000000-0000-0000-0000-000000000001");
    static final UUID VERSION=UUID.fromString("00000000-0000-0000-0000-000000000002");
    static final String HASH="a".repeat(64), HASH2="b".repeat(64);
    static final LocalDate DATE=LocalDate.of(2026,1,1);
    static final LocalDate FROM=DATE.minusYears(1), TO=DATE.plusYears(1);
    static final Instant NOW=DATE.atStartOfDay(ZoneOffset.UTC).toInstant();
    static final Instant PUBLISHED=NOW.minusSeconds(100), REVIEWED=PUBLISHED.minusSeconds(100);
    static UUID id(int i){return new UUID(0,i);}
    static RagRequest request(String q){return new RagRequest(RELEASE,"IR","شهر آزمون","منطقه 1",q,5,null);}
    static Candidate candidate(int id,Subject subject,String value){
        var r=new Review("VERIFIED","APPROVED","LAW",subject.name(),subject.expectedOperator(),subject.expectedOperator(),
                new BigDecimal(value),subject.expectedUnit(),"IR","شهر آزمون","منطقه 1",FROM,TO,FROM,TO,REVIEWED);
        var s=new Source(id(id+100),id(id+200),id(id+300),id(id+400),id(id+400),HASH,HASH,HASH2,
                2,2,2,10,null,null,"ARTICLE","متن مصنوعی آزمون\nماده نمونه شماره ۲");
        return new Candidate(RELEASE,VERSION,id(id),"PUBLISHED","PUBLISHED",HASH,PUBLISHED,true,r,s);
    }
    static Candidate floors(){return candidate(11,Subject.MAX_FLOORS,"4");}
    static Candidate withReview(Candidate c,Review r){return new Candidate(c.releaseId(),c.knowledgeVersionId(),c.ruleId(),c.releaseStatus(),c.versionStatus(),c.releaseHash(),c.publishedAt(),c.compatible(),r,c.source());}
    static Candidate withSource(Candidate c,Source s){return new Candidate(c.releaseId(),c.knowledgeVersionId(),c.ruleId(),c.releaseStatus(),c.versionStatus(),c.releaseHash(),c.publishedAt(),c.compatible(),c.review(),s);}
    static Candidate lifecycle(Candidate c,UUID release,String status,String versionStatus,boolean compatible){return new Candidate(release,c.knowledgeVersionId(),c.ruleId(),status,versionStatus,c.releaseHash(),c.publishedAt(),compatible,c.review(),c.source());}
    static Review scope(Review r,String country,String city,String district){return new Review(r.ruleStatus(),r.decision(),r.category(),r.subjectCode(),r.operator(),r.ruleOperator(),r.value(),r.unit(),country,city,district,r.validFrom(),r.validTo(),r.ruleFrom(),r.ruleTo(),r.reviewedAt());}
    static Review status(Review r,String rule,String decision,String category){return new Review(rule,decision,category,r.subjectCode(),r.operator(),r.ruleOperator(),r.value(),r.unit(),r.country(),r.city(),r.district(),r.validFrom(),r.validTo(),r.ruleFrom(),r.ruleTo(),r.reviewedAt());}
    static Review dates(Review r,LocalDate from,LocalDate to){return new Review(r.ruleStatus(),r.decision(),r.category(),r.subjectCode(),r.operator(),r.ruleOperator(),r.value(),r.unit(),r.country(),r.city(),r.district(),from,to,from,to,r.reviewedAt());}
    static Review semantics(Review r,String op,String ruleOp,String unit){return new Review(r.ruleStatus(),r.decision(),r.category(),r.subjectCode(),op,ruleOp,r.value(),unit,r.country(),r.city(),r.district(),r.validFrom(),r.validTo(),r.ruleFrom(),r.ruleTo(),r.reviewedAt());}
    static Source proof(Source s,UUID approvedDoc,String approvedHash,int end,int approvedPage,String quote){return new Source(s.nodeId(),s.parentNodeId(),s.artifactId(),s.documentId(),approvedDoc,s.documentSha256(),approvedHash,s.artifactSha256(),s.pageFrom(),end,approvedPage,s.documentPages(),s.documentFrom(),s.documentTo(),s.nodeType(),quote);}
    static Source documentDates(Source s,LocalDate from,LocalDate to){return new Source(s.nodeId(),s.parentNodeId(),s.artifactId(),s.documentId(),s.approvedDocumentId(),s.documentSha256(),s.approvedSha256(),s.artifactSha256(),s.pageFrom(),s.pageTo(),s.approvedPage(),s.documentPages(),from,to,s.nodeType(),s.text());}
    static RagRetriever.Result retrieve(RagRequest q,Candidate... candidates){return RagRetriever.retrieve(q,DATE,NOW,List.of(candidates),()->{});}
    static RagRetriever.Result retrieve(Candidate... candidates){return retrieve(request("چند طبقه میشه ساخت؟"),candidates);}
    static void check(boolean ok){if(!ok)throw new AssertionError("Assertion failed");}
    static void equal(Object expected,Object actual){if(!Objects.equals(expected,actual))throw new AssertionError("expected="+expected+" actual="+actual);}
    static <T extends Throwable>T throwsType(Class<T> expected,Runnable r){try{r.run();}catch(Throwable e){if(expected.isInstance(e))return expected.cast(e);throw new AssertionError("wrong exception",e);}throw new AssertionError("expected exception "+expected.getName());}
}
