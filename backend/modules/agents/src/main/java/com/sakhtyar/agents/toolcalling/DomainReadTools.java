package com.sakhtyar.agents.toolcalling;

import com.sakhtyar.analysis.feasibility.application.FeasibilityService;
import com.sakhtyar.casefile.application.CaseService;
import com.sakhtyar.contract.application.ContractService;
import com.sakhtyar.finance.application.FinancialAnalysisService;
import com.sakhtyar.property.application.PropertyService;
import com.sakhtyar.regulation.application.RegulationEvidenceService;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** Fixed application-service adapters. No repositories, raw DTO serialization, or model-calculated values. */
@Component
final class DomainReadTools implements ToolExecutionPipeline.Reader {
    private final CaseService cases;private final PropertyService properties;private final FeasibilityService feasibility;
    private final FinancialAnalysisService finance;private final RegulationEvidenceService regulations;private final ContractService contracts;
    DomainReadTools(CaseService cases,PropertyService properties,FeasibilityService feasibility,FinancialAnalysisService finance,
                    RegulationEvidenceService regulations,ContractService contracts){
        this.cases=cases;this.properties=properties;this.feasibility=feasibility;this.finance=finance;this.regulations=regulations;this.contracts=contracts;
    }
    @Override public Map<String,Object> read(ToolSpec spec,UUID caseId){
        try{return switch(spec){
            case CASE_SUMMARY -> caseSummary(caseId);
            case PROPERTY_FACTS -> property(caseId);
            case FEASIBILITY_SUMMARY -> feasibility(caseId);
            case FINANCIAL_SUMMARY -> financial(caseId,false);
            case PARTICIPATION_SHARES -> financial(caseId,true);
            case REGULATION_EVIDENCE -> regulations(caseId);
            case CONTRACT_REVIEW -> contract(caseId);
        };}catch(ResponseStatusException ex){
            if(ex.getStatusCode().value()==404)throw new ToolExecutionPipeline.MissingData();
            if(ex.getStatusCode().value()==401||ex.getStatusCode().value()==403)throw new SecurityException("TOOL_ACCESS_DENIED");
            throw ex;
        }catch(org.springframework.security.access.AccessDeniedException ex){throw new SecurityException("TOOL_ACCESS_DENIED");}
    }
    private Map<String,Object> caseSummary(UUID id){var x=cases.get(id);same(id,x.id());return values("caseId",x.id(),"status",x.status().name(),"landAreaM2",x.landAreaM2(),"updatedAt",x.updatedAt());}
    private Map<String,Object> property(UUID id){var x=properties.get(id);same(id,x.caseId());return values("propertyId",x.id(),"landAreaM2",x.landAreaM2(),"frontageM",x.frontageM(),"passageWidthM",x.passageWidthM(),"buildingAreaM2",x.buildingAreaM2(),"existingFloors",x.existingFloors(),"existingUnits",x.existingUnits(),"constructionYear",x.constructionYear(),"updatedAt",x.updatedAt());}
    private Map<String,Object> feasibility(UUID id){
        var all=feasibility.byCase(id);if(all.isEmpty())throw new ToolExecutionPipeline.MissingData();var x=all.getFirst();same(id,x.caseId());
        return values("assessmentId",x.id(),"scenarioId",x.scenarioId(),"scenarioCostSnapshotId",x.scenarioCostSnapshotId(),"urbanEvaluationId",x.urbanEvaluationId(),"status",x.status().name(),"scenarioCost",x.scenarioCost(),"currencyCode",x.costCurrencyCode(),"landAreaM2",x.landAreaM2(),"totalBuiltAreaM2",x.totalBuiltAreaM2(),"costPerBuiltM2",x.costPerBuiltM2(),"proposedFloors",x.proposedFloors(),"calculatedFar",x.calculatedFar(),"blockingReasonCount",x.blockingReasonCount(),"warningCount",x.warningCount(),"algorithmVersion",x.algorithmVersion(),"assessedAt",x.assessedAt());
    }
    private Map<String,Object> financial(UUID id,boolean shares){
        var all=finance.byCase(id);if(all.isEmpty())throw new ToolExecutionPipeline.MissingData();var x=all.getFirst();same(id,x.caseId());
        if(shares){
            if(x.allocations()==null||x.allocations().size()>32)throw new IllegalStateException("TOOL_ALLOCATION_LIMIT");
            var allocations=x.allocations().stream().map(a->new ToolOutput.Allocation(a.participantType().name(),a.valueSharePercent(),a.costSharePercent(),a.allocatedRevenue(),a.allocatedCost(),a.projectedNetValue())).toList();
            return values("financialAnalysisId",x.id(),"currencyCode",x.currencyCode(),"algorithmVersion",x.algorithmVersion(),"calculatedAt",x.calculatedAt(),"allocations",allocations);
        }
        return values("financialAnalysisId",x.id(),"scenarioId",x.scenarioId(),"feasibilityAssessmentId",x.feasibilityAssessmentId(),"currencyCode",x.currencyCode(),"grossRevenue",x.grossRevenue(),"totalProjectCost",x.totalProjectCost(),"projectedProfit",x.projectedProfit(),"roiPercent",x.roiPercent(),"profitMarginPercent",x.profitMarginPercent(),"algorithmVersion",x.algorithmVersion(),"calculatedAt",x.calculatedAt());
    }
    private Map<String,Object> regulations(UUID id){
        var x=regulations.municipalityInputs(id);
        if(!"APPROVED_PUBLISHED_KNOWLEDGE".equals(x.get("source"))||!Boolean.TRUE.equals(x.get("reviewRequired")))throw new IllegalStateException("TOOL_REGULATION_PROVENANCE_INVALID");
        var floors=ruleDecimal(x.get("allowedResidentialFloors"));var coverage=ruleDecimal(x.get("coverageRatio"));
        if(floors!=null&&(floors.signum()<0||floors.stripTrailingZeros().scale()>0)||coverage!=null&&(coverage.signum()<0||coverage.compareTo(BigDecimal.ONE)>0))throw new IllegalStateException("TOOL_REGULATION_BOUNDS");
        if(!(x.get("verifiedUrbanRuleIds") instanceof List<?> ids)||!(x.get("conflictingFields") instanceof List<?> conflicts))throw new IllegalStateException("TOOL_REGULATION_PROVENANCE_INVALID");
        if(ids.size()>64)throw new IllegalStateException("TOOL_REGULATION_EVIDENCE_LIMIT");
        var refs=new ArrayList<UUID>();for(Object item:ids){if(!(item instanceof String text)||!text.matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}"))throw new IllegalStateException("TOOL_REGULATION_PROVENANCE_INVALID");refs.add(UUID.fromString(text));}
        return values("allowedResidentialFloors",floors,"coverageRatio",coverage,"reviewRequired",true,"verifiedRuleCount",ids.size(),"verifiedRuleIds",refs,"source","APPROVED_PUBLISHED_KNOWLEDGE","conflictCount",conflicts.size(),"checkedAt",Instant.now());
    }
    private Map<String,Object> contract(UUID id){var x=contracts.review(id);return values("contractId",x.contractId(),"status",x.status(),"presentClauseCount",x.presentClauses().size(),"missingClauseCount",x.missingClauses().size(),"reviewRequired",true,"checkedAt",Instant.now());}
    private static BigDecimal ruleDecimal(Object x){
        if(x==null)return null;
        if(x instanceof String s&&s.length()<=48&&s.matches("[0-9]+(?:\\.[0-9]+)?"))return ToolOutput.decimal(new BigDecimal(s));
        return ToolOutput.decimal(x);
    }
    private static void same(UUID requested,UUID returned){if(!requested.equals(returned))throw new SecurityException("TOOL_CASE_MISMATCH");}
    private static Map<String,Object> values(Object... pairs){var map=new LinkedHashMap<String,Object>();for(int i=0;i<pairs.length;i+=2){if(pairs[i+1]!=null)map.put((String)pairs[i],pairs[i+1]);}return map;}
}
