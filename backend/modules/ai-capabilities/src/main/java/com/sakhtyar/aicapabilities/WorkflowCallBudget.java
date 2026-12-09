package com.sakhtyar.aicapabilities;
import com.sakhtyar.agentcontracts.*;
import java.time.*;
import java.util.*;
/** Local request-scoped attempt guard. Not monetary/tokenization/distributed reservation.
 * No response cache, persistence, or production wiring. Acquired attempts are consumed. */
public final class WorkflowCallBudget {
    private final AiCapabilityPort.ExecutionBinding binding;
    private final int maximumAttempts;private final long maximumEstimatedTokens;private final Clock clock;
    private int attempts;private long estimatedTokens;private final Set<Key> seen=new HashSet<>();
    private record Key(AiCapabilityPort.Code code,String version,String rawHash){}
    public WorkflowCallBudget(AiCapabilityPort.ExecutionBinding binding,int maximumAttempts,long maximumEstimatedTokens,Clock clock){
        this.binding=Objects.requireNonNull(binding);this.clock=Objects.requireNonNull(clock);if(maximumAttempts<1||maximumAttempts>64||maximumEstimatedTokens<1||maximumEstimatedTokens>1000000)throw deny();this.maximumAttempts=maximumAttempts;this.maximumEstimatedTokens=maximumEstimatedTokens;
    }
    public synchronized void consume(AiCapabilityPort.Invocation invocation,AiCapabilityPort.ExecutionBinding current,long tokenEstimate){
        if(Thread.currentThread().isInterrupted()||!binding.equals(current)||!clock.instant().isBefore(binding.validUntil())||tokenEstimate<1||tokenEstimate>maximumEstimatedTokens-estimatedTokens||attempts>=maximumAttempts)throw deny();
        var desc=CapabilityRegistry.require(invocation.code(),invocation.version());var msg=ContractXmlCodec.decode(invocation.xml(),desc.input());
        if(!msg.header().equals(binding.expectedHeader()))throw deny();
        var k=new Key(invocation.code(),invocation.version(),ContractXmlCodec.hash(ContractXmlCodec.encode(msg)));if(!seen.add(k))throw deny();attempts++;estimatedTokens+=tokenEstimate;
    }
    public synchronized int attempts(){return attempts;}
    private static IllegalStateException deny(){return new IllegalStateException("AI_LOCAL_CALL_BUDGET_DENIED");}
}
