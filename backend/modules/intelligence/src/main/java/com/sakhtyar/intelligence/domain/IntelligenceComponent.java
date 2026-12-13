package com.sakhtyar.intelligence.domain;
import java.util.Map;
import java.util.Set;
public interface IntelligenceComponent {
    ComponentDescriptor descriptor();
    ComponentResult execute(ComponentContext context) throws Exception;
    /** Permissions come only from the registered server component. */
    default Set<String> requiredAuthorities() { return Set.of("AGENT_USE"); }
    /** Opt-in by reviewed server implementation, never by request config. */
    default boolean acceptsMultipleInputs() { return false; }
    default boolean acceptsIncompleteDependencies() { return false; }
    /** Opt in only after review: thread-safe, read-only domain access, independent request/transaction context, no provider, nested AgentBus, approval or external side effect. Existing implementations remain sequential. */
    default boolean parallelReadOnly() { return false; }
    record ComponentDescriptor(String id, String version, String inputType, String outputType, boolean aiRequired) {}
    record ComponentContext(String executionId, String inputArtifactId, Map<String,Object> config) {}
    enum Outcome { COMPLETED, PARTIAL, NEEDS_INPUT, FAILED, SKIPPED, APPROVAL_REQUIRED, CANCELLED }
    record ComponentResult(String outputArtifactId, Map<String,Object> metrics, Outcome outcome) {
        public ComponentResult(String outputArtifactId, Map<String,Object> metrics) {
            this(outputArtifactId,metrics,Outcome.COMPLETED);
        }
        public ComponentResult { if(outcome==null) throw new IllegalArgumentException("WORKFLOW_OUTCOME_REQUIRED"); }
    }
}
