package com.sakhtyar.airuntime.mcp;

import java.time.Instant;
import java.util.*;

/** Internal v1 contract, NOT a claim of A2A wire compatibility. No implementation/bean or transport yet. */
public interface A2aTaskPort {
    String VERSION="1.0";
    enum Capability { CONNECTOR_STATUS }
    enum State { SUBMITTED, WORKING, INPUT_REQUIRED, COMPLETED, FAILED, CANCELLED }
    record AgentCard(String agentId,String contractVersion,Set<Capability> capabilities){
        public AgentCard{if(agentId==null||!agentId.matches("[a-z][a-z0-9-]{0,63}")||!VERSION.equals(contractVersion)||capabilities==null||capabilities.isEmpty())throw new IllegalArgumentException("A2A_CARD_INVALID");capabilities=Set.copyOf(capabilities);}
    }
    record Task(UUID taskId,UUID correlationId,Capability capability,Instant expiresAt){
        public Task{Objects.requireNonNull(taskId);Objects.requireNonNull(correlationId);Objects.requireNonNull(capability);Objects.requireNonNull(expiresAt);}
    }
    record Evidence(String sourceId,String sha256,Instant observedAt){
        public Evidence{if(sourceId==null||!sourceId.matches("[a-z][a-z0-9-]{0,63}")||sha256==null||!sha256.matches("[0-9a-f]{64}")||observedAt==null)throw new IllegalArgumentException("A2A_EVIDENCE_INVALID");}
    }
    record TaskStatus(UUID taskId,State state,List<Evidence> evidence){
        public TaskStatus{Objects.requireNonNull(taskId);Objects.requireNonNull(state);if(evidence==null||evidence.size()>16||(!evidence.isEmpty()&&state!=State.COMPLETED))throw new IllegalArgumentException("A2A_STATUS_INVALID");evidence=List.copyOf(evidence);}
    }
    AgentCard card();
    TaskStatus submit(Task task);
    TaskStatus status(UUID taskId);
    TaskStatus cancel(UUID taskId);
}
