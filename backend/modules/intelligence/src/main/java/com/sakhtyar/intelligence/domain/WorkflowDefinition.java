package com.sakhtyar.intelligence.domain;
import java.util.List;

/** Versioned topology. Legacy three-argument steps retain strict dependency semantics. */
public record WorkflowDefinition(String id, String version, List<Step> steps) {
    public WorkflowDefinition { if (steps != null) steps = java.util.Collections.unmodifiableList(new java.util.ArrayList<>(steps)); }
    public enum Condition { ALL_SUCCESS, ANY_SUCCESS, ALL_COMPLETED }
    public enum FailurePolicy { STOP_WORKFLOW, SKIP_DEPENDENTS }
    public record Step(String id, String componentId, List<String> dependsOn,
                       Condition condition, String componentVersion, Integer timeoutSeconds, FailurePolicy failurePolicy) {
        public Step(String id, String componentId, List<String> dependsOn) {
            this(id,componentId,dependsOn,Condition.ALL_SUCCESS,null,null,null);
        }
        public Step(String id,String componentId,List<String> dependsOn,Condition condition,String componentVersion){
            this(id,componentId,dependsOn,condition,componentVersion,null,null);
        }
        public Step {
            if (dependsOn != null) dependsOn = java.util.Collections.unmodifiableList(new java.util.ArrayList<>(dependsOn));
            if (condition == null) condition = Condition.ALL_SUCCESS;
            if (timeoutSeconds == null) timeoutSeconds = 300;
            if (failurePolicy == null) failurePolicy = FailurePolicy.STOP_WORKFLOW;
        }
    }
}
