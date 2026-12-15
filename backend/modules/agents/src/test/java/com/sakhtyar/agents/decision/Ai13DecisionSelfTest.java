package com.sakhtyar.agents.decision;

import static com.sakhtyar.agents.decision.DecisionContract.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;

/** Synthetic data only. Executable with the two existing domain calculator sources and Java 21. */
public final class Ai13DecisionSelfTest {
    private static int count;
    private static final Instant NOW=Instant.parse("2026-01-20T12:00:00Z");
    private static final UUID CASE=id(1),PROPERTY=id(2),A=id(3),B=id(4),TRACE=id(5),P1=id(6),P2=id(7);
    private static UUID id(int n){return new UUID(0,n);}
    private static BigDecimal d(String x){return new BigDecimal(x);}
    private static void ok(String name,boolean b){if(!b)throw new AssertionError(name);count++;System.out.println("[PASS] "+name);}
    private static void reject(String name,Runnable r){try{r.run();throw new AssertionError("Expected rejection: "+name);}catch(IllegalArgumentException ex){ok(name,true);}}
    private static boolean eq(BigDecimal a,String b){return a!=null&&a.compareTo(d(b))==0;}
    private static Option option(UUID id,UUID caseId,String currency,Feasibility f,String regulation,boolean certified,int conflicts,Instant at,String revenue,String cost,String roi){
        return new Option(caseId,PROPERTY,new Evidence(id,id(10),id(11),id(12),id(13),at,at,"1.0","1.0","2.0"),
                new LegalEvidence(List.of(id(14)),conflicts,at,certified),currency,f,regulation,0,0,d(cost),d(cost),d(revenue),d(cost),d(revenue).subtract(d(cost)),roi==null?null:d(roi),d("25"),d("100"));}
    private static Option goodA(){return option(A,CASE,"IRR",Feasibility.FEASIBLE,"COMPLIANT",true,0,NOW,"1000","600","66.666667");}
    private static Option goodB(){return option(B,CASE,"IRR",Feasibility.FEASIBLE,"COMPLIANT",true,0,NOW,"900","500","80");}
    private static DecisionRequest request(String budget,Criterion... c){return new DecisionRequest(VERSION,List.of(A,B),"IRR",d(budget),List.of(c));}
    private static Criterion w(Metric m,String w){return new Criterion(m,d(w));}
    private static Report run(DecisionRequest r,Option a,Option b){return DecisionEngine.compare(CASE,r,List.of(a,b),NOW,TRACE);}
    private static ScenarioRequest shocks(){return new ScenarioRequest(VERSION,A,List.of(new Shock(Scenario.CONSERVATIVE,d("-10"),d("0"),d("10")),new Shock(Scenario.BASE,d("0"),d("0"),d("0")),new Shock(Scenario.OPTIMISTIC,d("10"),d("0"),d("-10"))));}
    public static void main(String[] args){count=0;
        var a=goodA();var b=goodB();var r=request("1000",w(Metric.ROI,"100"));var result=run(r,a,b);
        ok("ROI ranks B",result.topIds().equals(List.of(B)));ok("rank and score",result.options().getFirst().rank()==1&&eq(result.options().getFirst().score(),"1"));
        ok("cost minimized",run(request("1000",w(Metric.COST,"100")),a,b).topIds().equals(List.of(B)));
        ok("equal profits share rank",run(request("1000",w(Metric.PROFIT,"100")),a,b).topIds().equals(List.of(A,B)));
        ok("ties explicit",run(request("1000",w(Metric.PROFIT,"100")),a,b).recommendation()==Recommendation.REVIEW_TIED_OPTIONS);
        ok("hard budget removes A",run(request("550",w(Metric.ROI,"100")),a,b).options().stream().filter(x->x.option().id().equals(A)).allMatch(x->x.rank()==null&&x.state()==State.BLOCKED));
        ok("all blocked",run(request("100",w(Metric.ROI,"100")),a,b).recommendation()==Recommendation.NO_RANKING);
        ok("single survivor not decision",run(request("550",w(Metric.ROI,"100")),a,b).recommendation()==Recommendation.ONLY_ONE_ELIGIBLE);
        var conditional=option(A,CASE,"IRR",Feasibility.CONDITIONAL,"REVIEW_REQUIRED",false,0,NOW,"1000","600","66.666667");
        ok("conditional not ranked",run(r,conditional,b).options().stream().filter(x->x.option().id().equals(A)).allMatch(x->x.rank()==null&&x.state()==State.INSUFFICIENT_DATA));
        ok("historical compliant without current certificate not ranked",run(r,option(A,CASE,"IRR",Feasibility.FEASIBLE,"COMPLIANT",false,0,NOW,"1000","600","66.666667"),b).topIds().equals(List.of(B)));
        ok("conflicting evidence blocked",run(r,option(A,CASE,"IRR",Feasibility.FEASIBLE,"COMPLIANT",true,1,NOW,"1000","600","66.666667"),b).options().stream().anyMatch(x->x.option().id().equals(A)&&x.state()==State.BLOCKED));
        ok("stale evidence unranked",run(r,option(A,CASE,"IRR",Feasibility.FEASIBLE,"COMPLIANT",true,0,NOW.minus(Duration.ofDays(31)),"1000","600","66.666667"),b).topIds().equals(List.of(B)));
        ok("future evidence unranked",run(r,option(A,CASE,"IRR",Feasibility.FEASIBLE,"COMPLIANT",true,0,NOW.plusSeconds(1),"1000","600","66.666667"),b).topIds().equals(List.of(B)));
        ok("missing ROI not imputed",run(r,option(A,CASE,"IRR",Feasibility.FEASIBLE,"COMPLIANT",true,0,NOW,"1000","600",null),b).options().stream().anyMatch(x->x.option().id().equals(A)&&x.rank()==null&&x.metrics().stream().anyMatch(m->m.metric()==Metric.ROI&&m.value()==null)));
        ok("risk likelihood unknown",result.options().stream().flatMap(x->x.risks().stream()).allMatch(x->x.likelihood()==Confidence.UNKNOWN));
        ok("no authority or model",result.humanReviewRequired()&&!result.writeEnabled()&&!result.modelInvoked());
        ok("snapshot stable despite ordering/trace",result.snapshotSha256().equals(DecisionEngine.compare(CASE,new DecisionRequest(VERSION,List.of(B,A),"IRR",d("1000.00"),r.criteria()),List.of(b,a),NOW,id(99)).snapshotSha256()));
        ok("snapshot changes with weight/budget",!result.snapshotSha256().equals(run(request("999",w(Metric.ROI,"100")),a,b).snapshotSha256()));
        var weighted=run(request("1000",w(Metric.COST,"50"),w(Metric.ROI,"50")),a,b);
        ok("weight perturbation count",weighted.weightSensitivity().size()==4);ok("contributions typed",weighted.options().getFirst().contributions().size()==2);
        reject("cross case option",()->run(r,option(A,id(99),"IRR",Feasibility.FEASIBLE,"COMPLIANT",true,0,NOW,"1000","600","66.666667"),b));
        reject("mixed currency",()->run(r,option(A,CASE,"EUR",Feasibility.FEASIBLE,"COMPLIANT",true,0,NOW,"1000","600","66.666667"),b));
        reject("weight total",()->run(request("1000",w(Metric.ROI,"99")),a,b));
        reject("negative weight",()->run(request("1000",w(Metric.ROI,"-1"),w(Metric.PROFIT,"101")),a,b));
        reject("duplicate criterion",()->run(request("1000",w(Metric.ROI,"50"),w(Metric.ROI,"50")),a,b));
        reject("duplicate option ids",()->run(new DecisionRequest(VERSION,List.of(A,A),"IRR",d("1000"),r.criteria()),a,b));
        reject("oversized decimal",()->run(request("1E+100",w(Metric.ROI,"100")),a,b));
        var baseline=new FinancialInputs(d("100"),d("10"),d("0"),d("600"),d("0"),d("0"),d("0"));
        // Calculator's actual margin is 40%, not the generic MCDA fixture's 25%.
        var x=new Option(conditional.caseId(),conditional.propertyId(),conditional.evidence(),conditional.legalEvidence(),conditional.currency(),conditional.feasibility(),conditional.regulationStatus(),0,0,d("600"),d("600"),d("1000"),d("600"),d("400"),d("66.666667"),d("40"),d("100"));
        var p=DecisionDrafts.project(x,baseline,shocks(),NOW,TRACE);
        ok("three scenario projections",p.projections().size()==3);ok("conservative golden profit 240",eq(p.projections().get(0).profit(),"240"));
        ok("base golden profit 400",eq(p.projections().get(1).profit(),"400"));ok("optimistic golden profit 560",eq(p.projections().get(2).profit(),"560"));
        ok("scenario draft only",p.humanReviewRequired()&&!p.writeEnabled());
        ok("scenario hash stable",p.snapshotSha256().equals(DecisionDrafts.project(x,baseline,shocks(),NOW,id(111)).snapshotSha256()));
        reject("source totals mismatch",()->DecisionDrafts.project(conditional,baseline,shocks(),NOW,TRACE));
        reject("wrong shock sign",()->DecisionDrafts.project(x,baseline,new ScenarioRequest(VERSION,A,List.of(new Shock(Scenario.CONSERVATIVE,d("10"),d("0"),d("10")),shocks().shocks().get(1),shocks().shocks().get(2))),NOW,TRACE));
        reject("base not zero",()->DecisionDrafts.project(x,baseline,new ScenarioRequest(VERSION,A,List.of(shocks().shocks().get(0),new Shock(Scenario.BASE,d("1"),d("0"),d("0")),shocks().shocks().get(2))),NOW,TRACE));
        var before=List.of(new Allocation(P1,d("50"),d("50"),d("500"),d("300"),d("200")),new Allocation(P2,d("50"),d("50"),d("500"),d("300"),d("200")));
        var nr=new NegotiationRequest(VERSION,A,List.of(new Share(P1,d("60"),d("50")),new Share(P2,d("40"),d("50"))));
        var n=DecisionDrafts.negotiate(x,baseline,before,nr,NOW,TRACE);
        ok("owner hypothetical net delta +100",eq(n.allocations().get(0).netDelta(),"100"));ok("other net delta -100",eq(n.allocations().get(1).netDelta(),"-100"));
        ok("no approval or send",n.humanReviewRequired()&&!n.sendEnabled()&&!n.writeEnabled());
        ok("negotiation deterministic",n.snapshotSha256().equals(DecisionDrafts.negotiate(x,baseline,before.reversed(),new NegotiationRequest(VERSION,A,nr.shares().reversed()),NOW,id(100)).snapshotSha256()));
        reject("foreign allocation",()->DecisionDrafts.negotiate(x,baseline,before,new NegotiationRequest(VERSION,A,List.of(new Share(id(80),d("60"),d("50")),nr.shares().get(1))),NOW,TRACE));
        reject("share total not 100",()->DecisionDrafts.negotiate(x,baseline,before,new NegotiationRequest(VERSION,A,List.of(new Share(P1,d("61"),d("50")),nr.shares().get(1))),NOW,TRACE));
        System.out.println("AI13 standalone checks passed="+count+" failed=0 skipped=0");
    }
}
