package com.sakhtyar.agents.core;

import com.sakhtyar.audit.application.AuditService;
import com.sakhtyar.agents.conversation.AgentConversationService;
import com.sakhtyar.agents.security.AgentDataAdmission;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import org.springframework.web.server.ResponseStatusException;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Autowired;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class AgentBus {

    private static final Logger log = LoggerFactory.getLogger(AgentBus.class);
    private static final int MAX_DEPTH = 12;

    private final AgentRegistry registry;
    private final AuditService auditService;
    private final AgentDataAdmission admission;
    private final AgentConversationService conversations;
    private volatile AgentMeters meters=AgentMeters.disabled();

    @Autowired(required=false)
    void setMeterRegistry(MeterRegistry registry){meters=new AgentMeters(registry);}

    public AgentBus(AgentRegistry registry, AuditService auditService,
                    AgentDataAdmission admission, AgentConversationService conversations) {
        this.registry = registry;
        this.auditService = auditService;
        this.admission = admission;
        this.conversations = conversations;
    }

    public AgentExecutionContext newExecutionContext() {
        return AgentExecutionContext.root(this,new AgentExecutionScope(admission,conversations));
    }

    public AgentResult invoke(AgentType type, AgentRequest request) {
        return invoke(type, request, newExecutionContext());
    }

    public AgentResult invoke(
            AgentType type,
            AgentRequest request,
            AgentExecutionContext context
    ) {
        return invokeGuarded(type,request,context,result -> {});
    }

    /** Internal opt-in property XML exchange. No external API or default route is enabled. */
    PropertyXmlExchange.Result invokePropertyXml(byte[] xml,AgentRequest trusted,UUID correlation){
        AgentRequest input=AgentInputSnapshot.copy(trusted);
        PropertyXmlExchange.validateRequest(xml,input,correlation);
        var response=new java.util.concurrent.atomic.AtomicReference<PropertyXmlExchange.Result>();
        invokeGuarded(AgentType.PROPERTY,input,newExecutionContext(),result ->
                response.set(PropertyXmlExchange.response(input,correlation,result)));
        return Objects.requireNonNull(response.get(),"PROPERTY_XML_RESULT_REQUIRED");
    }

    private AgentResult invokeGuarded(AgentType type,AgentRequest request,AgentExecutionContext context,
                                      java.util.function.Consumer<AgentResult> responseGuard){
        long measuredAt=System.nanoTime();
        AgentMeters.Outcome outcome=AgentMeters.Outcome.ERROR;
        try {
            AgentResult result=invokeAdmitted(type,request,context,responseGuard);
            outcome=AgentMeters.Outcome.valueOf(result.status().name());
            return result;
        } catch (CancellationException ex) {
            outcome=AgentMeters.Outcome.CANCELLED;throw ex;
        } catch (SecurityException | ResponseStatusException | IllegalArgumentException ex) {
            outcome=AgentMeters.Outcome.REJECTED;throw ex;
        } finally {
            meters.agent(type,outcome,Duration.ofNanos(System.nanoTime()-measuredAt).toMillis());
        }
    }

    private AgentResult invokeAdmitted(AgentType type,AgentRequest request,AgentExecutionContext context,
                                      java.util.function.Consumer<AgentResult> responseGuard){
        Objects.requireNonNull(type);
        Objects.requireNonNull(context);
        request=context.bind(this,request);
        context.permit();
        if (context.contains(type)) {
            return AgentResult.failed(
                    type,
                    "چرخه فراخوانی بین Agentها شناسایی شد: " + context.callChain()
            );
        }
        if (context.depth() >= MAX_DEPTH) {
            return AgentResult.failed(type, "حداکثر عمق فراخوانی Agentها رد شد.");
        }

        try (var trace=AgentTraceContext.open(context.correlation())) {
        SakhtyarAgent agent = registry.require(type);
        AgentExecutionContext child = context.enter(type);
        long startedAt = System.nanoTime();
        AgentResult result;

        try {
            result = agent.execute(request, child);
            if (result == null) {
                result = AgentResult.failed(type, "Agent نتیجه‌ای برنگرداند.");
            }
        } catch (SecurityException | CancellationException | ResponseStatusException ex) {
            throw ex;
        } catch (Exception ex) {
            log.warn("Agent {} failed for request {} (exception type only): {}", type, request.requestId(), ex.getClass().getSimpleName());
            result = AgentResult.failed(type, "اجرای Agent با خطا مواجه شد: " + safeMessage(ex));
        } finally {
            child.close();
        }

        context.recheck();
        requireResult(type,request,result);
        responseGuard.accept(result);
        context.recheck();
        audit(agent, request, result, Duration.ofNanos(System.nanoTime()-startedAt).toMillis());
        context.remember(type, result);
        return result;
        }
    }

    private static void requireResult(AgentType type,AgentRequest request,AgentResult result){
        if(result.agent()!=type||result.status()==null||!Double.isFinite(result.confidence()))
            throw new IllegalStateException("AGENT_RESULT_CONTRACT_INVALID");
        if(result.data().containsKey("caseId")){
            Object actual=result.data().get("caseId");
            if(actual instanceof String value){try{actual=UUID.fromString(value);}catch(IllegalArgumentException ex){throw new SecurityException("AGENT_RESULT_CASE_MISMATCH");}}
            if(!Objects.equals(request.caseId(),actual))throw new SecurityException("AGENT_RESULT_CASE_MISMATCH");
        }
    }

    private void audit(
            SakhtyarAgent agent,
            AgentRequest request,
            AgentResult result,
            long durationMs
    ) {
        var payload=AgentAuditMetadata.of(result,durationMs);
        try {
            auditService.record(
                    "AGENT_EXECUTION",
                    request.requestId(),
                    "AGENT_" + agent.type().name() + "_" + result.status().name(),
                    payload
            );
        } catch (RuntimeException ex) {
            meters.auditFailure(agent.type());
            log.warn("Could not persist agent audit event (exception type only): {}", ex.getClass().getSimpleName());
        }
    }

    private String safeMessage(Exception ex) {
        // Exception messages can include provider payloads, credentials or personal text.
        return ex.getClass().getSimpleName();
    }
}
