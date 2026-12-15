package com.sakhtyar.agents.decision;

import static com.sakhtyar.agents.decision.DecisionContract.*;
import com.sakhtyar.agents.core.AgentTraceContext;
import com.sakhtyar.agents.security.AgentDataAdmission;
import com.sakhtyar.airuntime.api.RuntimeSafety;
import com.sakhtyar.analysis.feasibility.application.FeasibilityService;
import com.sakhtyar.finance.api.FinanceDtos.FinancialAnalysisResponse;
import com.sakhtyar.finance.application.FinancialAnalysisService;
import com.sakhtyar.regulation.application.RegulationEvidenceService;
import com.sakhtyar.regulation.application.RegulationService;
import java.time.*;
import java.util.*;
import java.util.concurrent.CancellationException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Server-owned, read-only adapter for persisted REAL snapshots. No client-supplied metrics or case scope. */
@Service
public class DecisionService {
    private final AgentDataAdmission admission;
    private final FinancialAnalysisService finance;
    private final FeasibilityService feasibility;
    private final RegulationService regulation;
    private final RegulationEvidenceService evidence;
    private final boolean enabled;
    public DecisionService(AgentDataAdmission admission,FinancialAnalysisService finance,FeasibilityService feasibility,
                           RegulationService regulation,RegulationEvidenceService evidence,
                           @Value("${sakhtyar.ai.decision.enabled:false}") boolean enabled){
        this.admission=admission;this.finance=finance;this.feasibility=feasibility;this.regulation=regulation;this.evidence=evidence;this.enabled=enabled;
    }
    public record Capability(String version,boolean enabled,boolean legalCoverageCertified,boolean modelInvoked,boolean writeEnabled){}
    public Capability capability(UUID caseId){
        authenticate(caseId);return new Capability(VERSION,enabled&&!RuntimeSafety.stopped(),false,false,false);
    }
    @Transactional(readOnly=true,timeout=20)
    public Report compare(UUID caseId,DecisionRequest request){
        var r=DecisionEngine.validate(request);
        try(var trace=AgentTraceContext.openRequest()){
            var guard=begin(caseId);var legal=currentEvidence(guard);List<Option> options=new ArrayList<>();
            for(UUID id:r.financialAnalysisIds()){var loaded=load(guard,id,legal);options.add(loaded.option());}
            var result=DecisionEngine.compare(caseId,r,options,guard.asOf,AgentTraceContext.correlationOrNew());guard.check();return result;
        }
    }
    @Transactional(readOnly=true,timeout=20)
    public ScenarioReport scenarios(UUID caseId,ScenarioRequest request){
        var r=DecisionDrafts.validate(request);
        try(var trace=AgentTraceContext.openRequest()){
            var guard=begin(caseId);var loaded=load(guard,r.financialAnalysisId(),currentEvidence(guard));
            var result=DecisionDrafts.project(loaded.option(),inputs(loaded.finance()),r,guard.asOf,AgentTraceContext.correlationOrNew());guard.check();return result;
        }
    }
    @Transactional(readOnly=true,timeout=20)
    public NegotiationDraft negotiation(UUID caseId,NegotiationRequest request){
        var r=DecisionDrafts.validate(request);
        try(var trace=AgentTraceContext.openRequest()){
            var guard=begin(caseId);var loaded=load(guard,r.financialAnalysisId(),currentEvidence(guard));var f=loaded.finance();
            if(f.allocations()==null||f.allocations().size()>32)throw unavailable();
            var allocations=f.allocations().stream().map(a->new Allocation(a.id(),a.valueSharePercent(),a.costSharePercent(),a.allocatedRevenue(),a.allocatedCost(),a.projectedNetValue())).toList();
            var result=DecisionDrafts.negotiate(loaded.option(),inputs(f),allocations,r,guard.asOf,AgentTraceContext.correlationOrNew());guard.check();return result;
        }
    }
    private record Loaded(Option option,FinancialAnalysisResponse finance){}
    private Loaded load(Guard guard,UUID id,LegalEvidence current){
        guard.check();
        try{
            var f=finance.get(id);guard.check();
            if(f==null||!id.equals(f.id())||!guard.caseId.equals(f.caseId())||f.feasibilityAssessmentId()==null)throw missing();
            var a=feasibility.get(f.feasibilityAssessmentId());guard.check();
            if(a==null||!f.feasibilityAssessmentId().equals(a.id())||!guard.caseId.equals(a.caseId())||f.propertyId()==null||!f.propertyId().equals(a.propertyId())
                    ||f.scenarioId()==null||!f.scenarioId().equals(a.scenarioId())||!Objects.equals(f.currencyCode(),a.costCurrencyCode())||a.urbanEvaluationId()==null)throw missing();
            var u=regulation.evaluation(a.urbanEvaluationId());guard.check();
            if(u==null||!a.urbanEvaluationId().equals(u.id())||!f.propertyId().equals(u.propertyId())||!f.scenarioId().equals(u.scenarioId())||u.inputSnapshot()==null
                    ||!guard.caseId.toString().equals(u.inputSnapshot().get("caseId"))||u.status()==null||!u.status().name().equals(a.regulationStatus()))throw missing();
            // Fail closed on historical conflicts and rule references no longer in current approved evidence.
            Object conflicts=u.inputSnapshot().get("conflictRuleIds");
            if(!(conflicts instanceof List<?> conflictList)||conflictList.size()>64||u.results()==null||u.results().size()>64)throw unavailable();
            var historical=u.results().stream().map(x->x.ruleId()).toList();
            if(historical.stream().anyMatch(Objects::isNull))throw unavailable();
            // Missing/expired old rules are not current conflicts; historical numeric snapshots remain viewable.
            boolean referencesCurrent=!historical.isEmpty()&&current.currentRuleIds().containsAll(historical);
            int conflictCount=Math.max(current.conflictCount(),conflictList.size());
            // Current HEAD's RegulationService deliberately never certifies full legal coverage (always REVIEW_REQUIRED on known-rule success).
            // Do not infer or manufacture coverage certification from old COMPLIANT records or from presence of rule IDs.
            var legal=new LegalEvidence(current.currentRuleIds(),conflictCount,current.checkedAt(),false);
            if(!referencesCurrent && !historical.isEmpty())legal=new LegalEvidence(current.currentRuleIds(),conflictCount,null,false);
            String material=code(f.inputSnapshot(),"materialCostAlgorithmVersion");
            if(!Objects.equals(material,code(a.inputSnapshot(),"materialCostAlgorithmVersion")))material=null;
            if(!Objects.equals(code(f.inputSnapshot(),"scenarioCostSnapshotId"),Objects.toString(a.scenarioCostSnapshotId(),null)))throw unavailable();
            var e=new Evidence(f.id(),a.id(),f.scenarioId(),a.scenarioCostSnapshotId(),a.urbanEvaluationId(),f.calculatedAt(),a.assessedAt(),f.algorithmVersion(),a.algorithmVersion(),material);
            var o=new Option(guard.caseId,f.propertyId(),e,legal,f.currencyCode(),Feasibility.valueOf(a.status().name()),a.regulationStatus(),a.blockingReasonCount(),a.warningCount(),a.scenarioCost(),f.baseConstructionCost(),f.grossRevenue(),f.totalProjectCost(),f.projectedProfit(),f.roiPercent(),f.profitMarginPercent(),f.sellableAreaM2());
            DecisionEngine.validateOption(o,guard.caseId,f.currencyCode());
            // Recompute only through the existing authoritative calculator; never rank altered or corrupted persisted totals.
            DecisionDrafts.verifyFinancial(o,inputs(f));
            return new Loaded(o,f);
        }catch(ResponseStatusException ex){if(ex.getStatusCode().value()==404||ex.getStatusCode().value()==403)throw missing();throw ex;}
        catch(org.springframework.security.access.AccessDeniedException ex){throw missing();}
        catch(IllegalArgumentException ex){throw missing();}
    }
    private LegalEvidence currentEvidence(Guard guard){
        guard.check();var data=evidence.municipalityInputs(guard.caseId);guard.check();
        if(data==null||!"APPROVED_PUBLISHED_KNOWLEDGE".equals(data.get("source"))||!Boolean.TRUE.equals(data.get("reviewRequired"))
                ||!(data.get("verifiedUrbanRuleIds") instanceof List<?> ids)||ids.size()>64||!(data.get("conflictingFields") instanceof List<?> conflicts)||conflicts.size()>64)throw unavailable();
        var rules=new TreeSet<UUID>(Comparator.comparing(UUID::toString));
        for(Object x:ids){if(!(x instanceof String s)||!s.matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}"))throw unavailable();rules.add(UUID.fromString(s));}
        return new LegalEvidence(List.copyOf(rules),conflicts.size(),guard.asOf,false);
    }
    private static String code(Map<String,Object> source,String key){Object x=source==null?null:source.get(key);return x instanceof String s?s:null;}
    private static FinancialInputs inputs(FinancialAnalysisResponse f){return new FinancialInputs(f.sellableAreaM2(),f.expectedSalePricePerM2(),f.otherRevenue(),f.baseConstructionCost(),f.additionalCost(),f.financingCost(),f.taxesAndFees());}
    private record Identity(Authentication authentication,String actor,Set<String> authorities){}
    private Identity authenticate(UUID caseId){
        if(caseId==null)throw missing();var auth=SecurityContextHolder.getContext().getAuthentication();
        String actor=admission.requireCase(caseId);
        if(auth==null||auth!=SecurityContextHolder.getContext().getAuthentication()||!Objects.equals(actor,auth.getName())||auth.getAuthorities()==null)throw denied();
        var codes=new HashSet<String>();for(var g:auth.getAuthorities()){if(g==null||g.getAuthority()==null)throw denied();codes.add(g.getAuthority());}
        if(!codes.containsAll(Set.of("AGENT_USE","CASE_READ"))||codes.contains("ROLE_TESTER"))throw denied();
        return new Identity(auth,actor,Set.copyOf(codes));
    }
    private Guard begin(UUID caseId){var identity=authenticate(caseId);var guard=new Guard(caseId,identity);guard.check();return guard;}
    private final class Guard {
        final UUID caseId;final Identity identity;final Thread owner=Thread.currentThread();final long start=System.nanoTime();final Instant asOf=Instant.now();
        Guard(UUID caseId,Identity identity){this.caseId=caseId;this.identity=identity;}
        void check(){if(owner!=Thread.currentThread())throw denied();if(!enabled||RuntimeSafety.stopped())throw unavailable();
            if(Thread.currentThread().isInterrupted()||System.nanoTime()-start>=20_000_000_000L)throw new CancellationException("DECISION_CANCELLED_OR_EXPIRED");
            var actual=authenticate(caseId);if(identity.authentication()!=actual.authentication()||!identity.actor().equals(actual.actor())||!identity.authorities().equals(actual.authorities()))throw denied();
            if(!enabled||RuntimeSafety.stopped())throw unavailable();
            if(Thread.currentThread().isInterrupted()||System.nanoTime()-start>=20_000_000_000L)throw new CancellationException("DECISION_CANCELLED_OR_EXPIRED");
        }
    }
    private static ResponseStatusException denied(){return new ResponseStatusException(HttpStatus.FORBIDDEN,"DECISION_ACCESS_DENIED");}
    private static ResponseStatusException missing(){return new ResponseStatusException(HttpStatus.NOT_FOUND,"DECISION_SOURCE_NOT_FOUND");}
    private static ResponseStatusException unavailable(){return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"DECISION_UNAVAILABLE");}
}
