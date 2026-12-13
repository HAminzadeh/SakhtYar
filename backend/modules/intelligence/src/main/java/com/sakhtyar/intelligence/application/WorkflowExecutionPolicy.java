package com.sakhtyar.intelligence.application;
import com.sakhtyar.intelligence.domain.*;
import static com.sakhtyar.intelligence.domain.IntelligenceComponent.Outcome;
import java.util.*;

/** All decisions are deterministic; no client-supplied expressions or implicit coercion. */
public final class WorkflowExecutionPolicy {
    private WorkflowExecutionPolicy(){}
    public static void validateContracts(WorkflowDefinition workflow,ComponentRegistry registry){
        var nodes=new HashMap<String,WorkflowDefinition.Step>();
        for(var s:workflow.steps()) nodes.put(s.id(),s);
        for(var s:workflow.steps()){
            var component=registry.find(s.componentId()).orElseThrow(()->invalid("WORKFLOW_COMPONENT_UNKNOWN"));
            var descriptor=component.descriptor();
            if(s.componentVersion()!=null && !s.componentVersion().equals(descriptor.version())) throw invalid("WORKFLOW_COMPONENT_VERSION_MISMATCH");
            if(s.dependsOn().size()>1 && !component.acceptsMultipleInputs()) throw invalid("WORKFLOW_JOIN_NOT_SUPPORTED");
            if(s.condition()!=WorkflowDefinition.Condition.ALL_SUCCESS && !component.acceptsIncompleteDependencies()) throw invalid("WORKFLOW_CONDITION_NOT_SUPPORTED");
            for(String d:s.dependsOn()){
                var predecessor=registry.find(nodes.get(d).componentId()).orElseThrow(()->invalid("WORKFLOW_COMPONENT_UNKNOWN"));
                if(!Objects.equals(predecessor.descriptor().outputType(),descriptor.inputType())) throw invalid("WORKFLOW_SCHEMA_MISMATCH");
            }
        }
    }
    private static IllegalArgumentException invalid(String code){return new IllegalArgumentException(code);}
    public static boolean eligible(WorkflowDefinition.Step s,Map<String,Outcome> outcomes){
        if(s.dependsOn().isEmpty()) return true;
        var values=s.dependsOn().stream().map(outcomes::get).toList();
        if(values.stream().anyMatch(Objects::isNull)) return false;
        // Never allow an approval or cancellation barrier to be bypassed by a join.
        if(values.contains(Outcome.APPROVAL_REQUIRED)||values.contains(Outcome.CANCELLED)) return false;
        return switch(s.condition()){
            case ALL_SUCCESS -> values.stream().allMatch(v->v==Outcome.COMPLETED);
            case ANY_SUCCESS -> values.contains(Outcome.COMPLETED);
            case ALL_COMPLETED -> values.stream().noneMatch(v->v==Outcome.SKIPPED);
        };
    }
    public static Map<String,String> dependencyOutputs(WorkflowDefinition.Step s,Map<String,String> outputs,Map<String,Outcome> outcomes){
        var selected=new LinkedHashMap<String,String>();
        for(String d:s.dependsOn()) if(outcomes.get(d)==Outcome.COMPLETED && outputs.get(d)!=null) selected.put(d,outputs.get(d));
        return Collections.unmodifiableMap(selected);
    }
    public static Outcome aggregate(Collection<Outcome> outcomes){
        for(var state:List.of(Outcome.CANCELLED,Outcome.FAILED,Outcome.APPROVAL_REQUIRED,Outcome.NEEDS_INPUT,Outcome.PARTIAL,Outcome.SKIPPED))
            if(outcomes.contains(state)) return state==Outcome.SKIPPED?Outcome.PARTIAL:state;
        return Outcome.COMPLETED;
    }
}
