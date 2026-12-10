package com.sakhtyar.agents.core;

import com.sakhtyar.audit.application.AuditPayloadSanitizer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
import org.slf4j.MDC;
import org.springframework.security.core.context.SecurityContextHolder;
import static com.sakhtyar.agents.core.AgentBoundaryFixture.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class AgentObservabilityTest {
    private final AgentBoundaryFixture f=new AgentBoundaryFixture();
    @BeforeEach void setup(){auth("synthetic-actor","AGENT_USE");}
    @AfterEach void clear(){SecurityContextHolder.clearContext();MDC.clear();Thread.interrupted();assertNull(AgentTraceContext.current());}
    private List<Map<String,Object>> capture(){
        List<Map<String,Object>> events=new ArrayList<>();
        doAnswer(i->{events.add(i.getArgument(3));return null;}).when(f.audit).record(anyString(),any(UUID.class),anyString(),anyMap());
        return events;
    }
    @Test void rootIdsAreGeneratedAndRestored(){
        try(var a=AgentTraceContext.openRequest()){
            UUID first=AgentTraceContext.correlationOrNew();
            try(var b=AgentTraceContext.openRequest()){assertNotEquals(first,AgentTraceContext.correlationOrNew());}
            assertEquals(first,AgentTraceContext.correlationOrNew());
        }
        assertNull(AgentTraceContext.current());assertNotEquals(AgentTraceContext.correlationOrNew(),AgentTraceContext.correlationOrNew());
    }
    @Test void rootCorrelationReachesNestedAgentAndParentInvocation(){
        var events=capture();var p=agent(AgentType.PROPERTY,(r,c)->success(AgentType.PROPERTY,Map.of()));
        var q=agent(AgentType.RESEARCH,(r,c)->{c.call(AgentType.PROPERTY,r);return success(AgentType.RESEARCH,Map.of());});
        try(var trace=AgentTraceContext.openRequest()){
            UUID root=AgentTraceContext.correlationOrNew();f.bus(p,q).invoke(AgentType.RESEARCH,f.request);
            assertEquals(2,events.size());assertEquals(root,events.get(0).get("agentCorrelationId"));assertEquals(root,events.get(1).get("agentCorrelationId"));
            assertEquals(events.get(1).get("agentInvocationId"),events.get(0).get("parentAgentInvocationId"));
            assertNotEquals(events.get(0).get("agentInvocationId"),events.get(1).get("agentInvocationId"));
            assertFalse(events.get(1).containsKey("parentAgentInvocationId"));
        }
    }
    @Test void sequentialStepsShareOnlyTheirExecutionCorrelation(){
        var events=capture();var p=agent(AgentType.PROPERTY,(r,c)->success(AgentType.PROPERTY,Map.of()));
        var bus=f.bus(p);var ctx=bus.newExecutionContext();ctx.call(AgentType.PROPERTY,f.request);ctx.call(AgentType.PROPERTY,f.request);bus.invoke(AgentType.PROPERTY,f.request);
        assertEquals(events.get(0).get("agentCorrelationId"),events.get(1).get("agentCorrelationId"));
        assertNotEquals(events.get(0).get("agentInvocationId"),events.get(1).get("agentInvocationId"));
        assertNotEquals(events.get(0).get("agentCorrelationId"),events.get(2).get("agentCorrelationId"));
    }
    @Test void newExecutionInsideAgentDoesNotInheritChildTrace(){
        UUID root=UUID.randomUUID();try(var trace=AgentTraceContext.open(root)){assertNotEquals(root,AgentTraceContext.newExecutionCorrelation());}
    }
    @Test void threadIsolationAndPoolReuse() throws Exception {
        try(var trace=AgentTraceContext.openRequest();var pool=Executors.newSingleThreadExecutor()){
            UUID root=AgentTraceContext.correlationOrNew();
            UUID other=pool.submit(()->{assertNull(AgentTraceContext.current());try(var child=AgentTraceContext.openRequest()){return AgentTraceContext.correlationOrNew();}}).get(5,TimeUnit.SECONDS);
            assertNotEquals(root,other);assertTrue(pool.submit(()->AgentTraceContext.current()==null).get(5,TimeUnit.SECONDS));assertEquals(root,AgentTraceContext.correlationOrNew());
        }
    }
    @Test void exceptionClosesTraceAndCountsRejection(){
        {var registry=new SimpleMeterRegistry();
            var p=agent(AgentType.PROPERTY,(r,c)->{throw new SecurityException("SYNTHETIC_SECRET");});var bus=f.bus(p);bus.setMeterRegistry(registry);
            assertThrows(SecurityException.class,()->bus.invoke(AgentType.PROPERTY,f.request));assertNull(AgentTraceContext.current());verifyNoInteractions(f.audit);
            assertEquals(1L,registry.get("sakhtyar.agent.execution").tags("agent","PROPERTY","outcome","REJECTED").timer().count());
        }
    }
    @Test void cancellationCountsWithoutAudit(){
        {var registry=new SimpleMeterRegistry();
            var p=agent(AgentType.PROPERTY,(r,c)->{throw new CancellationException("SYNTHETIC_SECRET");});var bus=f.bus(p);bus.setMeterRegistry(registry);
            assertThrows(CancellationException.class,()->bus.invoke(AgentType.PROPERTY,f.request));verifyNoInteractions(f.audit);assertNull(AgentTraceContext.current());
            assertEquals(1.0,registry.get("sakhtyar.agent.errors").tags("agent","PROPERTY","outcome","CANCELLED").counter().count());
        }
    }
    @Test void auditFailureDoesNotRepeatAgent(){
        {var registry=new SimpleMeterRegistry();
            var calls=new AtomicInteger();var p=agent(AgentType.PROPERTY,(r,c)->{calls.incrementAndGet();return success(AgentType.PROPERTY,Map.of());});
            doThrow(new IllegalStateException("SYNTHETIC_SECRET")).when(f.audit).record(anyString(),any(UUID.class),anyString(),anyMap());
            var bus=f.bus(p);bus.setMeterRegistry(registry);assertEquals(AgentStatus.SUCCESS,bus.invoke(AgentType.PROPERTY,f.request).status());
            assertEquals(1,calls.get());assertEquals(1.0,registry.get("sakhtyar.agent.audit.failures").tag("agent","PROPERTY").counter().count());
        }
    }
    @Test void auditMetadataNeverContainsLegacyContent(){
        var events=capture();var p=agent(AgentType.PROPERTY,(r,c)->new AgentResult(AgentType.PROPERTY,AgentStatus.PARTIAL,"SYNTHETIC_SECRET",Map.of("private","SYNTHETIC_SECRET"),List.of("SYNTHETIC_SECRET"),List.of("SYNTHETIC_SECRET"),0.5,Instant.now()));
        f.bus(p).invoke(AgentType.PROPERTY,f.request);var row=events.getFirst();var safe=AuditPayloadSanitizer.sanitize(row);
        assertEquals("PARTIAL",safe.get("status"));assertEquals("REAL",safe.get("scope"));assertEquals("1.0",safe.get("schemaVersion"));assertEquals(1,safe.get("warningCount"));assertEquals(1,safe.get("missingFieldCount"));assertTrue((Long)safe.get("durationMs")>=0);
        assertEquals(row.get("agentCorrelationId").toString(),safe.get("agentCorrelationId"));assertFalse(safe.toString().contains("SYNTHETIC_SECRET"));assertFalse(safe.containsKey("caseId"));assertFalse(safe.containsKey("conversationId"));
    }
    @Test void auditSanitizerRejectsClaimedStringsAndRetainsOnlyTypedTrace(){
        UUID id=UUID.randomUUID();MDC.put("correlationId","SYNTHETIC_SECRET");MDC.put("traceId","AABBCCDDEEFF00112233445566778899");
        var safe=AuditPayloadSanitizer.sanitize(Map.of("agentCorrelationId","SYNTHETIC_SECRET","agentInvocationId",id,"parentAgentInvocationId","bad","rawXml","SYNTHETIC_SECRET","caseId",id,"prompt","SYNTHETIC_SECRET","durationMs",-5));
        assertEquals(id.toString(),safe.get("agentInvocationId"));assertEquals("aabbccddeeff00112233445566778899",safe.get("traceId"));assertFalse(safe.containsKey("agentCorrelationId"));assertFalse(safe.containsKey("durationMs"));assertFalse(safe.containsKey("caseId"));assertFalse(safe.toString().contains("SYNTHETIC_SECRET"));assertEquals("SYNTHETIC_SECRET",MDC.get("correlationId"));
    }
    private static Set<String> tagValues(SimpleMeterRegistry registry,String meterName,String tagName){
        Set<String> values=new HashSet<>();
        for(var meter:registry.getMeters()){
            if(meterName.equals(meter.getId().getName())){
                String value=meter.getId().getTag(tagName);
                if(value!=null)values.add(value);
            }
        }
        return values;
    }
    @Test void meterLabelsHaveFiniteVocabulary(){
        {var registry=new SimpleMeterRegistry();
            var meter=new AgentMeters(registry);for(int i=0;i<200;i++)meter.gatewayAttempt("SYNTHETIC_SECRET_"+i,false,"SYNTHETIC_SECRET_"+i,2);
            assertEquals(200L,registry.get("sakhtyar.ai.route.attempt").tags("route","UNKNOWN","fallback","false","outcome","UNKNOWN").timer().count());
            // Timer SLOs may create multiple internal meter/statistic entries. Assert the
            // actual tag vocabulary instead of the implementation-dependent meter count.
            assertEquals(Set.of("UNKNOWN"),tagValues(registry,"sakhtyar.ai.route.attempt","route"));
            assertEquals(Set.of("UNKNOWN"),tagValues(registry,"sakhtyar.ai.route.attempt","outcome"));
            assertEquals(Set.of("false"),tagValues(registry,"sakhtyar.ai.route.attempt","fallback"));
            assertEquals(Set.of("UNKNOWN"),tagValues(registry,"sakhtyar.ai.route.errors","route"));
            assertEquals(Set.of("UNKNOWN"),tagValues(registry,"sakhtyar.ai.route.errors","outcome"));
            assertEquals(200.0,registry.get("sakhtyar.ai.route.errors").tags("route","UNKNOWN","fallback","false","outcome","UNKNOWN").counter().count());
            assertFalse(registry.getMeters().toString().contains("SYNTHETIC_SECRET"));
            meter.gatewayAttempt("DEFAULT",false,"SUCCESS",2);
            assertEquals(1L,registry.get("sakhtyar.ai.route.attempt").tags("route","DEFAULT","fallback","false","outcome","SUCCESS").timer().count());
            assertEquals(Set.of("UNKNOWN","DEFAULT"),tagValues(registry,"sakhtyar.ai.route.attempt","route"));
            assertEquals(Set.of("UNKNOWN","SUCCESS"),tagValues(registry,"sakhtyar.ai.route.attempt","outcome"));
        }
    }
    @Test void zeroAndUnknownTokensAreNotProvenUsage(){
        {var registry=new SimpleMeterRegistry();
            var meter=new AgentMeters(registry);meter.usageEvidence(0L,null);meter.usageEvidence(25L,1L);
            for(String direction:List.of("input","output")){
                assertEquals(1.0,registry.get("sakhtyar.ai.usage.reporting").tags("direction",direction,"evidence","NOT_PROVEN").counter().count());
                assertEquals(1.0,registry.get("sakhtyar.ai.usage.reporting").tags("direction",direction,"evidence","POSITIVE_REPORTED").counter().count());
            }
        }
    }
    @Test void noRegistryDoesNotChangeExecution(){assertDoesNotThrow(()->AgentMeters.disabled().agent(AgentType.PROPERTY,AgentMeters.Outcome.SUCCESS,1));}
    @Test void wrongResultStillRejectedAndCountsError(){
        {var registry=new SimpleMeterRegistry();
            var bus=f.bus(agent(AgentType.PROPERTY,(r,c)->success(AgentType.FINANCIAL,Map.of())));bus.setMeterRegistry(registry);
            assertThrows(IllegalStateException.class,()->bus.invoke(AgentType.PROPERTY,f.request));verifyNoInteractions(f.audit);assertNull(AgentTraceContext.current());assertEquals(1.0,registry.get("sakhtyar.agent.errors").tags("agent","PROPERTY","outcome","ERROR").counter().count());
        }
    }
}
