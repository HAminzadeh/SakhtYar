package com.sakhtyar.agents.decision;

import static com.sakhtyar.agents.decision.DecisionContract.*;
import static com.sakhtyar.agents.decision.DecisionEngine.*;
import com.sakhtyar.finance.application.FinancialCalculator;
import com.sakhtyar.sensitivity.application.SensitivityCalculator;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;

/** Hypothetical calculations only; reuses the real domain calculators, no persistence or outbound action. */
public final class DecisionDrafts {
    private DecisionDrafts() {}
    private static final Comparator<UUID> IDS=Comparator.comparing(UUID::toString);
    private static void validateDraft(Option o,FinancialInputs i,Instant asOf,UUID correlation){
        require(o!=null&&i!=null&&asOf!=null&&correlation!=null);validateOption(o,o.caseId(),o.currency());
        // Unlike a ranked recommendation, a hypothetical draft can be prepared from a conditional historical snapshot.
        // Never allow failed constraints, inconsistent/missing financial data or stale evidence.
        var cs=checks(o,null,asOf,List.of());
        require(cs.stream().noneMatch(c->c.result()==Check.FAIL));
        require(cs.stream().filter(c->Set.of(Constraint.CONSISTENCY,Constraint.COMPLETE_METRICS,Constraint.EVIDENCE_FRESHNESS).contains(c.constraint())).allMatch(c->c.result()==Check.PASS));
        verifyFinancial(o,i);
    }
    static void verifyFinancial(Option o,FinancialInputs i){
        for(var n:Arrays.asList(i.sellableAreaM2(),i.salePricePerM2(),i.otherRevenue(),i.baseConstructionCost(),i.additionalCost(),i.financingCost(),i.taxesAndFees()))nonnegative(n);
        require(same(i.sellableAreaM2(),o.sellableAreaM2())&&same(i.baseConstructionCost(),o.baseConstructionCost()));
        // Use the existing FinancialCalculator to verify the source project totals, including zero denominators.
        var baseline=new FinancialCalculator().calculate(input(i),List.of(new FinancialCalculator.Participant("PROJECT",HUNDRED,HUNDRED)));
        require(same(baseline.grossRevenue(),o.revenue())&&same(baseline.totalProjectCost(),o.cost())&&same(baseline.projectedProfit(),o.profit())
                && equalNullable(baseline.roiPercent(),o.roi())&&equalNullable(baseline.profitMarginPercent(),o.margin()));
    }
    private static boolean equalNullable(BigDecimal a,BigDecimal b){return a==null?b==null:same(a,b);}
    private static FinancialCalculator.Input input(FinancialInputs i){return new FinancialCalculator.Input(i.sellableAreaM2(),i.salePricePerM2(),i.otherRevenue(),i.baseConstructionCost(),i.additionalCost(),i.financingCost(),i.taxesAndFees());}
    private static Digest digest(String kind,Option o,FinancialInputs i,Instant asOf){return optionDigest(new Digest().field(VERSION).field(RULE_VERSION).field(kind).field(asOf),o)
            .field(i.sellableAreaM2()).field(i.salePricePerM2()).field(i.otherRevenue()).field(i.baseConstructionCost()).field(i.additionalCost()).field(i.financingCost()).field(i.taxesAndFees());}
    public static ScenarioRequest validate(ScenarioRequest r){require(r!=null);version(r.version());require(r.financialAnalysisId()!=null&&r.shocks().size()==3);
        var seen=EnumSet.noneOf(Scenario.class);for(Shock s:r.shocks()){require(s!=null&&s.scenario()!=null&&seen.add(s.scenario()));
            for(var n:Arrays.asList(s.salePriceChangePercent(),s.sellableAreaChangePercent(),s.constructionCostChangePercent())){decimal(n);require(n.scale()<=6&&n.compareTo(new BigDecimal("-99.999999"))>=0&&n.compareTo(new BigDecimal("1000"))<=0);}
            int direction=s.scenario()==Scenario.CONSERVATIVE?-1:s.scenario()==Scenario.OPTIMISTIC?1:0;
            require(direction==0?s.salePriceChangePercent().signum()==0&&s.sellableAreaChangePercent().signum()==0&&s.constructionCostChangePercent().signum()==0:
                    direction*s.salePriceChangePercent().signum()>=0&&direction*s.sellableAreaChangePercent().signum()>=0&&direction*s.constructionCostChangePercent().signum()<=0);}
        return new ScenarioRequest(VERSION,r.financialAnalysisId(),r.shocks().stream().sorted(Comparator.comparing(Shock::scenario)).toList());}
    public static ScenarioReport project(Option o,FinancialInputs i,ScenarioRequest request,Instant asOf,UUID correlation){
        var r=validate(request);validateDraft(o,i,asOf,correlation);require(r.financialAnalysisId().equals(o.id()));
        var b=new SensitivityCalculator.Baseline(i.sellableAreaM2(),i.salePricePerM2(),i.otherRevenue(),i.baseConstructionCost(),i.additionalCost(),i.financingCost(),i.taxesAndFees());
        var calc=new SensitivityCalculator();List<Projection> out=new ArrayList<>();Digest hash=digest("SCENARIOS",o,i,asOf);
        for(var s:r.shocks()){var p=calc.calculate(b,new SensitivityCalculator.Shock(s.salePriceChangePercent(),s.sellableAreaChangePercent(),s.constructionCostChangePercent()));
            if(s.scenario()==Scenario.BASE)require(same(p.grossRevenue(),o.revenue())&&same(p.totalProjectCost(),o.cost())&&same(p.projectedProfit(),o.profit())&&equalNullable(p.roiPercent(),o.roi())&&equalNullable(p.profitMarginPercent(),o.margin()));
            out.add(new Projection(s,p.adjustedSellableAreaM2(),p.adjustedSalePricePerM2(),p.adjustedBaseConstructionCost(),p.grossRevenue(),p.totalProjectCost(),p.projectedProfit(),p.roiPercent(),p.profitMarginPercent()));
            hash.field(s.scenario()).field(s.salePriceChangePercent()).field(s.sellableAreaChangePercent()).field(s.constructionCostChangePercent());}
        return new ScenarioReport(VERSION,o,i,List.copyOf(out),asOf,hash.finish(),correlation,true,false);}
    public static NegotiationRequest validate(NegotiationRequest r){require(r!=null);version(r.version());require(r.financialAnalysisId()!=null&&r.shares().size()>=2&&r.shares().size()<=32);
        Set<UUID> seen=new HashSet<>();BigDecimal v=BigDecimal.ZERO,c=BigDecimal.ZERO;for(var s:r.shares()){
            require(s!=null&&s.allocationId()!=null&&seen.add(s.allocationId()));nonnegative(s.valuePercent());nonnegative(s.costPercent());
            require(s.valuePercent().scale()<=6&&s.costPercent().scale()<=6&&s.valuePercent().compareTo(HUNDRED)<=0&&s.costPercent().compareTo(HUNDRED)<=0);v=v.add(s.valuePercent());c=c.add(s.costPercent());}
        require(same(v,HUNDRED)&&same(c,HUNDRED));return new NegotiationRequest(VERSION,r.financialAnalysisId(),r.shares().stream().sorted(Comparator.comparing(Share::allocationId,IDS)).toList());}
    public static NegotiationDraft negotiate(Option o,FinancialInputs i,List<Allocation> before,NegotiationRequest request,Instant asOf,UUID correlation){
        var r=validate(request);validateDraft(o,i,asOf,correlation);require(r.financialAnalysisId().equals(o.id())&&before!=null&&before.size()==r.shares().size());
        var byId=new HashMap<UUID,Allocation>();BigDecimal revenue=BigDecimal.ZERO,cost=BigDecimal.ZERO,valueShare=BigDecimal.ZERO,costShare=BigDecimal.ZERO;
        for(var a:before){require(a!=null&&a.allocationId()!=null&&byId.put(a.allocationId(),a)==null);nonnegative(a.revenue());nonnegative(a.cost());nonnegative(a.valuePercent());nonnegative(a.costPercent());decimal(a.net());
            require(a.valuePercent().compareTo(HUNDRED)<=0&&a.costPercent().compareTo(HUNDRED)<=0&&same(a.revenue().subtract(a.cost()),a.net()));revenue=revenue.add(a.revenue());cost=cost.add(a.cost());valueShare=valueShare.add(a.valuePercent());costShare=costShare.add(a.costPercent());}
        require(same(revenue,o.revenue())&&same(cost,o.cost())&&same(valueShare,HUNDRED)&&same(costShare,HUNDRED)&&byId.keySet().equals(new HashSet<>(r.shares().stream().map(Share::allocationId).toList())));
        var proposed=new FinancialCalculator().calculate(input(i),r.shares().stream().map(s->new FinancialCalculator.Participant(s.allocationId().toString(),s.valuePercent(),s.costPercent())).toList());
        require(same(proposed.grossRevenue(),o.revenue())&&same(proposed.totalProjectCost(),o.cost())&&same(proposed.projectedProfit(),o.profit()));
        List<AllocationDelta> out=new ArrayList<>();Digest hash=digest("NEGOTIATION",o,i,asOf).field(r.shares().size());
        for(int x=0;x<r.shares().size();x++){var s=r.shares().get(x);var p=proposed.allocations().get(x);var a=byId.get(s.allocationId());require(p.key().equals(s.allocationId().toString()));
            var next=new Allocation(s.allocationId(),s.valuePercent(),s.costPercent(),p.allocatedRevenue(),p.allocatedCost(),p.projectedNetValue());out.add(new AllocationDelta(a,next,next.net().subtract(a.net())));
            hash.field(a.allocationId()).field(a.valuePercent()).field(a.costPercent()).field(a.revenue()).field(a.cost()).field(a.net()).field(s.valuePercent()).field(s.costPercent());}
        return new NegotiationDraft(VERSION,o,i,List.copyOf(out),asOf,hash.finish(),correlation,true,false,false);}
}
