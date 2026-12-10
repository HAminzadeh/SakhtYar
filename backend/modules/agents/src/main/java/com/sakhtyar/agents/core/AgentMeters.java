package com.sakhtyar.agents.core;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/** Uses the existing application MeterRegistry; no transport, background worker, or dynamic labels. */
public final class AgentMeters {
    public enum Outcome { SUCCESS, PARTIAL, NEEDS_INPUT, FAILED, REJECTED, CANCELLED, ERROR }
    private static final Set<String> ROUTES=Set.of("DEFAULT","PRIMARY","FALLBACK","CANARY");
    private static final Set<String> ATTEMPT_OUTCOMES=Set.of("SUCCESS","FAILED","REJECTED");
    private static final System.Logger LOG=System.getLogger(AgentMeters.class.getName());
    private final MeterRegistry registry;
    public AgentMeters(MeterRegistry registry){this.registry=registry;}
    public static AgentMeters disabled(){return new AgentMeters(null);}
    private void safe(Runnable action){
        if(registry==null)return;
        try{action.run();}catch(RuntimeException ex){
            // Telemetry must not convert failure to success, change routing or retry the operation.
            LOG.log(System.Logger.Level.WARNING,"AI_METRIC_RECORD_FAILED");
        }
    }
    private static String tag(AgentType type){return type==null?"UNKNOWN":type.name();}
    private void timer(String name,long ms,String... tags){
        Timer.builder(name).tags(tags).serviceLevelObjectives(Duration.ofMillis(5),Duration.ofMillis(25),
                Duration.ofMillis(100),Duration.ofMillis(500),Duration.ofSeconds(1),Duration.ofSeconds(5),
                Duration.ofSeconds(30),Duration.ofMinutes(2),Duration.ofMinutes(5))
                .register(registry).record(Math.max(0,ms),TimeUnit.MILLISECONDS);
    }
    public void agent(AgentType type,Outcome outcome,long ms){
        safe(()->{
            String[] tags={"agent",tag(type),"outcome",outcome.name()};
            timer("sakhtyar.agent.execution",ms,tags);
            if(outcome==Outcome.FAILED||outcome==Outcome.REJECTED||outcome==Outcome.CANCELLED||outcome==Outcome.ERROR)
                registry.counter("sakhtyar.agent.errors",tags).increment();
        });
    }
    public void auditFailure(AgentType type){safe(()->registry.counter("sakhtyar.agent.audit.failures","agent",tag(type)).increment());}
    public void gatewayAttempt(String route,boolean fallback,String outcome,long ms){
        safe(()->{
            // Even internal accidental arbitrary strings cannot create new tag values.
            String[] tags={"route",route!=null&&ROUTES.contains(route)?route:"UNKNOWN",
                    "fallback",Boolean.toString(fallback),"outcome",outcome!=null&&ATTEMPT_OUTCOMES.contains(outcome)?outcome:"UNKNOWN"};
            timer("sakhtyar.ai.route.attempt",ms,tags);
            if(!"SUCCESS".equals(outcome))registry.counter("sakhtyar.ai.route.errors",tags).increment();
        });
    }
    /** Legacy providers can report zero when unknown. Never infer measured zero from those counters. */
    public void usageEvidence(Long input,Long output){
        safe(()->{
            usage("input",input);usage("output",output);
        });
    }
    private void usage(String direction,Long value){
        registry.counter("sakhtyar.ai.usage.reporting","direction",direction,
                "evidence",value!=null&&value>0?"POSITIVE_REPORTED":"NOT_PROVEN").increment();
    }
}
