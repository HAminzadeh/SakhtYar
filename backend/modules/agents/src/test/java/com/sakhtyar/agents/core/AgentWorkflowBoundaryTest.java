package com.sakhtyar.agents.core;

import com.sakhtyar.agents.agent.LegalAgent;
import com.sakhtyar.agents.orchestrator.AgentOrchestrator;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
import org.springframework.security.core.context.SecurityContextHolder;
import static org.junit.jupiter.api.Assertions.*;
import static com.sakhtyar.agents.core.AgentBoundaryFixture.*;

class AgentWorkflowBoundaryTest {
    private final AgentBoundaryFixture f=new AgentBoundaryFixture();
    @BeforeEach void authorize(){auth("synthetic-actor","AGENT_USE");}
    @AfterEach void clear(){SecurityContextHolder.clearContext();}
    private SakhtyarAgent persian(String intent){return agent(AgentType.PERSIAN,(r,c)->success(AgentType.PERSIAN,Map.of("intent",intent,"normalizedParameters",Map.of())));}
    private SakhtyarAgent stage(AgentType type,AtomicInteger count){return agent(type,(r,c)->{count.incrementAndGet();return success(type,Map.of());});}
    @Test void unsupportedIntentDoesNotDefaultToProperty(){var n=new AtomicInteger();var r=new AgentOrchestrator(f.bus(persian("UNREVIEWED"),stage(AgentType.PROPERTY,n))).execute(f.request);assertEquals(AgentStatus.NEEDS_INPUT,r.status());assertNull(r.intent());assertEquals(List.of("intent"),r.missingFields());assertEquals(0,n.get());}
    @Test void incompletePersianStopsWorkflow(){var n=new AtomicInteger();var p=agent(AgentType.PERSIAN,(r,c)->AgentResult.needsInput(AgentType.PERSIAN,"synthetic",Map.of(),List.of("intent")));var r=new AgentOrchestrator(f.bus(p,stage(AgentType.PROPERTY,n))).execute(f.request);assertEquals(AgentStatus.NEEDS_INPUT,r.status());assertEquals(0,n.get());}
    @Test void failedPersianStopsWorkflow(){var n=new AtomicInteger();var p=agent(AgentType.PERSIAN,(r,c)->AgentResult.failed(AgentType.PERSIAN,"synthetic"));var r=new AgentOrchestrator(f.bus(p,stage(AgentType.PROPERTY,n))).execute(f.request);assertEquals(AgentStatus.FAILED,r.status());assertEquals(0,n.get());}
    @Test void failedDependencyStopsLaterSteps(){var n=new AtomicInteger();var p=agent(AgentType.PROPERTY,(r,c)->AgentResult.failed(AgentType.PROPERTY,"synthetic"));var r=new AgentOrchestrator(f.bus(persian("PARTNERSHIP_ANALYSIS"),p,stage(AgentType.MUNICIPALITY,n))).execute(f.request);assertEquals(AgentStatus.FAILED,r.status());assertEquals(0,n.get());assertFalse(r.results().containsKey("MUNICIPALITY"));}
    @Test void missingDependencyStopsLaterSteps(){var n=new AtomicInteger();var p=agent(AgentType.PROPERTY,(r,c)->AgentResult.needsInput(AgentType.PROPERTY,"synthetic",Map.of(),List.of("landAreaM2")));var r=new AgentOrchestrator(f.bus(persian("BUILDABILITY_ANALYSIS"),p,stage(AgentType.MUNICIPALITY,n))).execute(f.request);assertEquals(AgentStatus.NEEDS_INPUT,r.status());assertEquals(0,n.get());assertEquals(List.of("landAreaM2"),r.missingFields());}
    @Test void allSevenKnownIntentsRetainDeclaredWorkflow(){for(AgentIntent intent:AgentIntent.values()){var all=new ArrayList<SakhtyarAgent>();all.add(persian(intent.name()));for(AgentType t:AgentType.values())if(t!=AgentType.PERSIAN)all.add(stage(t,new AtomicInteger()));var result=new AgentOrchestrator(f.bus(all.toArray(SakhtyarAgent[]::new))).execute(f.request);assertEquals(AgentWorkflowType.fromIntent(intent),result.workflow());assertEquals(AgentStatus.SUCCESS,result.status());}}
    @Test void directLegalCallDoesNotTurnContractFailureIntoSuccess(){var c=agent(AgentType.CONTRACT,(r,x)->AgentResult.failed(AgentType.CONTRACT,"synthetic"));assertEquals(AgentStatus.FAILED,f.bus(c,new LegalAgent()).invoke(AgentType.LEGAL,f.request).status());}
    @Test void directLegalCallPreservesPartialDependency(){var c=agent(AgentType.CONTRACT,(r,x)->new AgentResult(AgentType.CONTRACT,AgentStatus.PARTIAL,"synthetic",Map.of(),List.of(),List.of("contractText"),0.5,Instant.now()));var result=f.bus(c,new LegalAgent()).invoke(AgentType.LEGAL,f.request);assertEquals(AgentStatus.PARTIAL,result.status());assertEquals(List.of("contractText"),result.missingFields());}
}
