package com.sakhtyar.intelligence.application;
import static com.sakhtyar.intelligence.api.IntelligenceDtos.*;
import com.sakhtyar.intelligence.domain.IntelligenceComponent;
import com.sakhtyar.intelligence.domain.IntelligenceComponent.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class Ai04WorkflowExecutorTest {
    private final JdbcTemplate jdbc=mock(JdbcTemplate.class);
    @BeforeEach void authorize(){auth("AGENT_USE");}
    @AfterEach void clear(){SecurityContextHolder.clearContext();}
    private void auth(String... roles){SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("synthetic-actor","synthetic",Arrays.stream(roles).map(SimpleGrantedAuthority::new).toList()));}
    private IntelligenceComponent component(String id,Function<ComponentContext,ComponentResult> body,boolean join){return new IntelligenceComponent(){
        public ComponentDescriptor descriptor(){return new ComponentDescriptor(id,"1","X","X",false);}
        public ComponentResult execute(ComponentContext c){return body.apply(c);}
        public boolean acceptsMultipleInputs(){return join;}
    };}
    private WorkflowExecutor executor(IntelligenceComponent... components){return new WorkflowExecutor(new ComponentRegistry(List.of(components)),new WorkflowDagValidator(),jdbc);}
    private ExecuteWorkflowRequest request(StepRequest... steps){return new ExecuteWorkflowRequest("synthetic","1",List.of(steps),"root",Map.of());}
    @Test void testerDeniedBeforeDatabase(){auth("AGENT_USE","ROLE_TESTER");var e=executor();try{assertThrows(SecurityException.class,()->e.execute(request(new StepRequest("a","a",List.of()))));verifyNoInteractions(jdbc);}finally{e.closeParallel();}}
    @Test void anonymousDeniedBeforeDatabase(){SecurityContextHolder.clearContext();var e=executor();try{assertThrows(SecurityException.class,()->e.execute(request(new StepRequest("a","a",List.of()))));verifyNoInteractions(jdbc);}finally{e.closeParallel();}}
    @Test void missingComponentDeniedBeforeDatabase(){var e=executor();try{assertThrows(IllegalArgumentException.class,()->e.execute(request(new StepRequest("a","missing",List.of()))));verifyNoInteractions(jdbc);}finally{e.closeParallel();}}
    @Test void incompleteDependencyBlocksDownstream(){var n=new AtomicInteger();var e=executor(component("a",c->new ComponentResult(null,Map.of(),Outcome.NEEDS_INPUT),false),component("b",c->{n.incrementAndGet();return new ComponentResult("b",Map.of());},false));try{var r=e.execute(request(new StepRequest("a","a",List.of()),new StepRequest("b","b",List.of("a"))));assertEquals("NEEDS_INPUT",r.status());assertEquals("SKIPPED",r.steps().get(1).status());assertEquals(0,n.get());}finally{e.closeParallel();}}
    @Test void multiInputJoinHasNoArbitraryPrimary(){var e=executor(component("a",c->new ComponentResult("A",Map.of()),false),component("b",c->new ComponentResult("B",Map.of()),false),component("join",c->{assertNull(c.inputArtifactId());assertEquals(Map.of("a","A","b","B"),c.config().get("dependencyOutputs"));return new ComponentResult("joined",Map.of());},true));try{var r=e.execute(request(new StepRequest("a","a",List.of()),new StepRequest("b","b",List.of()),new StepRequest("join","join",List.of("a","b"))));assertEquals("COMPLETED",r.status());assertEquals("joined",r.steps().getLast().outputArtifactId());}finally{e.closeParallel();}}
    @Test void approvalStopsEvenIndependentNextStep(){var n=new AtomicInteger();var e=executor(component("a",c->new ComponentResult(null,Map.of(),Outcome.APPROVAL_REQUIRED),false),component("b",c->{n.incrementAndGet();return new ComponentResult("b",Map.of());},false));try{var r=e.execute(request(new StepRequest("a","a",List.of()),new StepRequest("b","b",List.of())));assertEquals("APPROVAL_REQUIRED",r.status());assertEquals(0,n.get());}finally{e.closeParallel();}}
    @Test void reservedConfigRejectedBeforeWrite(){var e=executor(component("a",c->new ComponentResult("A",Map.of()),false));try{var r=new ExecuteWorkflowRequest("synthetic","1",List.of(new StepRequest("a","a",List.of())),"root",Map.of("dependencyOutputs",Map.of("spoofed","id")));assertThrows(IllegalArgumentException.class,()->e.execute(r));verifyNoInteractions(jdbc);}finally{e.closeParallel();}}
    @Test void explicitComponentAuthorityRequiredBeforeWrite(){var c=new IntelligenceComponent(){public ComponentDescriptor descriptor(){return new ComponentDescriptor("a","1","X","X",false);}public ComponentResult execute(ComponentContext c){throw new AssertionError("must not run");}public Set<String> requiredAuthorities(){return Set.of("REVIEW_AUTHORITY");}};var e=executor(c);try{assertThrows(SecurityException.class,()->e.execute(request(new StepRequest("a","a",List.of()))));verifyNoInteractions(jdbc);}finally{e.closeParallel();}}
    @Test void legacyFailureStopsIndependentStep(){var n=new AtomicInteger();var e=executor(component("a",c->new ComponentResult(null,Map.of(),Outcome.FAILED),false),component("b",c->{n.incrementAndGet();return new ComponentResult("b",Map.of());},false));try{assertEquals("FAILED",e.execute(request(new StepRequest("a","a",List.of()),new StepRequest("b","b",List.of()))).status());assertEquals(0,n.get());}finally{e.closeParallel();}}
    @Test void explicitSkipDependentsPreservesIndependentStep(){var n=new AtomicInteger();var e=executor(component("a",c->new ComponentResult(null,Map.of(),Outcome.FAILED),false),component("b",c->{n.incrementAndGet();return new ComponentResult("B",Map.of());},false));try{var first=new StepRequest("a","a",List.of(),null,null,null,com.sakhtyar.intelligence.domain.WorkflowDefinition.FailurePolicy.SKIP_DEPENDENTS);assertEquals("FAILED",e.execute(request(first,new StepRequest("b","b",List.of()))).status());assertEquals(1,n.get());}finally{e.closeParallel();}}
    @Test void invalidTimeoutRejectedBeforeWrite(){var e=executor(component("a",c->new ComponentResult("A",Map.of()),false));try{assertThrows(IllegalArgumentException.class,()->e.execute(request(new StepRequest("a","a",List.of(),null,null,0,null))));verifyNoInteractions(jdbc);}finally{e.closeParallel();}}
    @Test void changedAuthenticationRejectsResult(){var e=executor(component("a",c->{auth("AGENT_USE");return new ComponentResult("A",Map.of());},false));try{assertThrows(SecurityException.class,()->e.execute(request(new StepRequest("a","a",List.of()))));}finally{e.closeParallel();}}
}
