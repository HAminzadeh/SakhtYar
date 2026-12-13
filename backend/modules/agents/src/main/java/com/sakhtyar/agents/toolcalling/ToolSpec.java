package com.sakhtyar.agents.toolcalling;

import com.sakhtyar.agents.core.AgentType;
import java.util.*;

/** Closed, reviewed tool catalogue. No caller-supplied Java method or schema. */
public enum ToolSpec {
    CASE_SUMMARY("case-summary", "Read case status and stored area", "CaseService.get",
            tasks(AgentType.PROPERTY), permissions("CASE_READ"), fields("caseId:ID,status:CODE,landAreaM2:DECIMAL,updatedAt:TIME"), Set.of("caseId","status","updatedAt")),
    PROPERTY_FACTS("property-facts", "Read non-identifying property dimensions", "PropertyService.get",
            tasks(AgentType.PROPERTY, AgentType.CONSTRUCTION), permissions("CASE_READ","PROPERTY_READ"), fields("propertyId:ID,landAreaM2:DECIMAL,frontageM:DECIMAL,passageWidthM:DECIMAL,buildingAreaM2:DECIMAL,existingFloors:DECIMAL,existingUnits:DECIMAL,constructionYear:DECIMAL,updatedAt:TIME"), Set.of("propertyId","landAreaM2","updatedAt")),
    FEASIBILITY_SUMMARY("feasibility-summary", "Read latest persisted feasibility, built area and construction cost", "FeasibilityService.byCase",
            tasks(AgentType.CONSTRUCTION, AgentType.FINANCIAL), permissions("CASE_READ"), fields("assessmentId:ID,scenarioId:ID,scenarioCostSnapshotId:ID,urbanEvaluationId:ID,status:CODE,scenarioCost:DECIMAL,currencyCode:CURRENCY,landAreaM2:DECIMAL,totalBuiltAreaM2:DECIMAL,costPerBuiltM2:DECIMAL,proposedFloors:DECIMAL,calculatedFar:DECIMAL,blockingReasonCount:DECIMAL,warningCount:DECIMAL,algorithmVersion:CODE,assessedAt:TIME"), Set.of("assessmentId","status","scenarioCost","currencyCode","totalBuiltAreaM2","algorithmVersion","assessedAt")),
    FINANCIAL_SUMMARY("financial-summary", "Read persisted project costs, revenue, profit, ROI and profit margin", "FinancialAnalysisService.byCase",
            tasks(AgentType.FINANCIAL), permissions("CASE_READ"), fields("financialAnalysisId:ID,scenarioId:ID,feasibilityAssessmentId:ID,currencyCode:CURRENCY,grossRevenue:DECIMAL,totalProjectCost:DECIMAL,projectedProfit:DECIMAL,roiPercent:DECIMAL,profitMarginPercent:DECIMAL,algorithmVersion:CODE,calculatedAt:TIME"), Set.of("financialAnalysisId","currencyCode","grossRevenue","totalProjectCost","projectedProfit","roiPercent","algorithmVersion","calculatedAt")),
    PARTICIPATION_SHARES("participation-shares", "Read anonymous persisted participation allocations, not participant identities", "FinancialAnalysisService.byCase",
            tasks(AgentType.FINANCIAL), permissions("CASE_READ"), fields("financialAnalysisId:ID,currencyCode:CURRENCY,algorithmVersion:CODE,calculatedAt:TIME,allocations:ALLOCATIONS"), Set.of("financialAnalysisId","currencyCode","algorithmVersion","calculatedAt","allocations")),
    REGULATION_EVIDENCE("regulation-evidence", "Read reviewed published floor and coverage constraints; not legal permission", "RegulationEvidenceService.municipalityInputs",
            tasks(AgentType.MUNICIPALITY,AgentType.CONSTRUCTION,AgentType.LEGAL), permissions("CASE_READ"), fields("allowedResidentialFloors:DECIMAL,coverageRatio:DECIMAL,reviewRequired:BOOLEAN,verifiedRuleCount:DECIMAL,verifiedRuleIds:IDS,source:CODE,conflictCount:DECIMAL,checkedAt:TIME"), Set.of("allowedResidentialFloors","coverageRatio","reviewRequired","verifiedRuleCount","verifiedRuleIds","source","checkedAt")),
    CONTRACT_REVIEW("contract-review", "Read clause presence counts; not legal approval", "ContractService.review",
            tasks(AgentType.CONTRACT,AgentType.LEGAL), permissions("CASE_READ"), fields("contractId:ID,status:CODE,presentClauseCount:DECIMAL,missingClauseCount:DECIMAL,reviewRequired:BOOLEAN,checkedAt:TIME"), Set.of("contractId","status","presentClauseCount","missingClauseCount","reviewRequired","checkedAt"));

    public static final String VERSION = "1.0";
    public static final int TIMEOUT_MS = 5000;
    public enum Effect { READ_ONLY, DRAFT, WRITE, EXTERNAL }
    public enum Kind { DECIMAL, CODE, CURRENCY, ID, TIME, BOOLEAN, ALLOCATIONS, IDS }
    private final String id, description, owner;
    private final Set<AgentType> tasks;
    private final Set<String> permissions;
    private final Map<String,Kind> schema;
    private final Set<String> required;
    ToolSpec(String id,String description,String owner,Set<AgentType> tasks,Set<String> permissions,Map<String,Kind> schema,Set<String> required){
        this.id=id;this.description=description;this.owner=owner;this.tasks=tasks;this.permissions=permissions;this.schema=schema;this.required=required;
        if(!schema.keySet().containsAll(required)||schema.size()>24)throw new IllegalStateException("TOOL_SCHEMA_INVALID");
    }
    public String id(){return id;}
    public String owner(){return owner;}
    public Set<String> permissions(){return permissions;}
    public Map<String,Kind> schema(){return schema;}
    public Set<String> required(){return required;}
    public boolean eligible(AgentType task,Set<String> authorities){return tasks.contains(task)&&authorities.containsAll(permissions);}
    public Descriptor descriptor(){return new Descriptor(id,VERSION,description,owner,Effect.READ_ONLY,permissions,Map.of(),schema,required,TIMEOUT_MS,true,0);}
    public record Descriptor(String id,String version,String description,String owner,Effect effect,Set<String> permissions,
            Map<String,String> inputSchema,Map<String,Kind> outputSchema,Set<String> requiredOutputFields,int timeoutMs,
            boolean readOnlyIdempotent,int maxModelArguments){}
    static Optional<ToolSpec> find(String id){return Arrays.stream(values()).filter(x->x.id.equals(id)).findFirst();}
    private static Set<AgentType> tasks(AgentType... entries){var set=EnumSet.of(AgentType.RESEARCH);Collections.addAll(set,entries);return Collections.unmodifiableSet(set);}
    private static Set<String> permissions(String... entries){var set=new TreeSet<>(List.of(entries));set.add("AGENT_USE");return Collections.unmodifiableSet(set);}
    private static Map<String,Kind> fields(String declaration){var map=new LinkedHashMap<String,Kind>();for(String field:declaration.split(",")){var parts=field.split(":");if(map.put(parts[0],Kind.valueOf(parts[1]))!=null)throw new IllegalStateException("DUPLICATE_TOOL_FIELD");}return Collections.unmodifiableMap(map);}
}
