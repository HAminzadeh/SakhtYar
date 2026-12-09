package com.sakhtyar.agentcontracts;

import java.util.Objects;
import java.time.Instant;

/** Independent port contract. No provider/SDK, prompt, endpoint, or secret in its public API.
 * PRE-01 has no production implementation; PRE-02 must bind actual authenticated server context.
 * Declared XML/header fields are not proof of caller identity or authorization.
 */
@FunctionalInterface
public interface AiCapabilityPort {
    enum Code { INTENT_DETECTION, ENTITY_EXTRACTION, TEXT_SUMMARIZATION, TEXT_CLASSIFICATION,
        TEXT_EXPLANATION, QUESTION_GENERATION, RESPONSE_GENERATION, INCONSISTENCY_DETECTION }
    enum Status { DISABLED, SUCCESS, PARTIAL, NEEDS_INPUT, FAILED }
    record Invocation(Code code, String version, byte[] xml) {
        public Invocation {
            Objects.requireNonNull(code); Objects.requireNonNull(version); Objects.requireNonNull(xml);
            if (!ContractSchemas.VERSION.equals(version) || xml.length==0 || xml.length>ContractSchemas.MAX_BYTES)
                throw new IllegalArgumentException("CAPABILITY_CONTRACT_INVALID");
            xml=xml.clone();
        }
        @Override public byte[] xml(){return xml.clone();}
    }
    /** Server-adapter binding, never deserialized from XML or accepted as a credential.
     * Future app wiring MUST construct it from authenticated state, validate freshness, ACL,
     * and compare declared metadata. PRE-01 never authorizes or invokes a model.
     */
    record ExecutionBinding(String actorRef, String sourceModule,
                            ContractSchemas.DeclaredHeader expectedHeader, Instant validUntil) {
        public ExecutionBinding {
            Objects.requireNonNull(actorRef); Objects.requireNonNull(sourceModule);
            Objects.requireNonNull(expectedHeader); Objects.requireNonNull(validUntil);
            if(actorRef.isBlank() || actorRef.length()>256 || !sourceModule.matches("[a-z][a-z0-9-]{0,63}"))
                throw new IllegalArgumentException("CAPABILITY_BINDING_INVALID");
        }
    }
    record Result(Status status, String code, byte[] xml) {
        public Result {
            Objects.requireNonNull(status); Objects.requireNonNull(code);
            if (!code.matches("[A-Z][A-Z0-9_]{0,95}"))throw new IllegalArgumentException("CAPABILITY_RESULT_CODE_INVALID");
            if(xml!=null && (xml.length==0||xml.length>ContractSchemas.MAX_BYTES))throw new IllegalArgumentException("CAPABILITY_RESULT_SIZE");
            if(status==Status.DISABLED && xml!=null)throw new IllegalArgumentException("DISABLED_RESULT_PAYLOAD");
            if((status==Status.SUCCESS || status==Status.PARTIAL || status==Status.NEEDS_INPUT) && xml==null)
                throw new IllegalArgumentException("CAPABILITY_RESULT_PAYLOAD_REQUIRED");
            xml=xml==null?null:xml.clone();
        }
        @Override public byte[] xml(){return xml==null?null:xml.clone();}
    }
    Result invoke(Invocation request, ExecutionBinding binding);
}
