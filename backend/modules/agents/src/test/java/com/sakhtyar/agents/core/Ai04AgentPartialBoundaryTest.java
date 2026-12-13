package com.sakhtyar.agents.core;
import com.sakhtyar.agents.orchestrator.AgentOrchestrator;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
import org.springframework.security.core.context.SecurityContextHolder;
import static org.junit.jupiter.api.Assertions.*;
import static com.sakhtyar.agents.core.AgentBoundaryFixture.*;

class Ai04AgentPartialBoundaryTest {
    private final AgentBoundaryFixture f=new AgentBoundaryFixture();
    @BeforeEach void authorize(){auth("synthetic-actor","AGENT_USE");}
    @AfterEach void clear(){SecurityContextHolder.clearContext();}
    private SakhtyarAgent persian(String intent){return agent(AgentType.PERSIAN,(r,c)->success(AgentType.PERSIAN,Map.of("intent",intent,"normalizedParameters",Map.of())));}
    private SakhtyarAgent partial(AgentType t){return agent(t,(r,c)->new AgentResult(t,AgentStatus.PARTIAL,"synthetic",Map.of(),List.of(),List.of("missing"),0.5,Instant.now()));}
    @Test void partialPropertyStopsPartnership(){
        var calls=new AtomicInteger();
        var municipality=agent(AgentType.MUNICIPALITY,(r,c)->{calls.incrementAndGet();return success(AgentType.MUNICIPALITY,Map.of());});
        var result=new AgentOrchestrator(f.bus(persian("PARTNERSHIP_ANALYSIS"),partial(AgentType.PROPERTY),municipality)).execute(f.request);
        assertEquals(AgentStatus.PARTIAL,result.status());assertEquals(0,calls.get());assertFalse(result.results().containsKey("MUNICIPALITY"));
    }
    @Test void partialContractAllowsOnlyLegalDiagnostics(){
        var calls=new AtomicInteger();
        var legal=agent(AgentType.LEGAL,(r,c)->{calls.incrementAndGet();assertEquals(AgentStatus.PARTIAL,c.resultOf(AgentType.CONTRACT).orElseThrow().status());return success(AgentType.LEGAL,Map.of());});
        var result=new AgentOrchestrator(f.bus(persian("CONTRACT_REVIEW"),partial(AgentType.CONTRACT),legal)).execute(f.request);
        assertEquals(1,calls.get());assertEquals(AgentStatus.PARTIAL,result.status());
    }
    @Test void syntheticPartnershipPreservesOrderAndExplicitInputs(){
        var order=new ArrayList<AgentType>();
        var agents=new ArrayList<SakhtyarAgent>();
        agents.add(agent(AgentType.PERSIAN,(r,c)->{order.add(AgentType.PERSIAN);return success(AgentType.PERSIAN,Map.of("intent","PARTNERSHIP_ANALYSIS","normalizedParameters",Map.of("landAreaM2",999,"city","synthetic-city")));}));
        var sequence=List.of(AgentType.PROPERTY,AgentType.MUNICIPALITY,AgentType.CONSTRUCTION,AgentType.VALUATION,AgentType.FINANCIAL);
        for(var type:sequence)agents.add(agent(type,(r,c)->{order.add(type);assertEquals(200,r.parameters().get("landAreaM2"));assertEquals("synthetic-city",r.parameters().get("city"));return success(type,Map.of());}));
        var request=f.request.mergeParameters(Map.of("landAreaM2",200));
        var result=new AgentOrchestrator(f.bus(agents.toArray(SakhtyarAgent[]::new))).execute(request);
        var expected=new ArrayList<AgentType>();expected.add(AgentType.PERSIAN);expected.addAll(sequence);
        assertEquals(expected,order);assertEquals(AgentStatus.SUCCESS,result.status());
    }
    @Test void syntheticResearchRemainsDeclaredRoute(){
        var research=agent(AgentType.RESEARCH,(r,c)->success(AgentType.RESEARCH,Map.of()));
        var result=new AgentOrchestrator(f.bus(persian("RESEARCH"),research)).execute(f.request);
        assertEquals(AgentWorkflowType.RESEARCH,result.workflow());assertEquals(List.of("PERSIAN","RESEARCH"),new ArrayList<>(result.results().keySet()));
    }
}
