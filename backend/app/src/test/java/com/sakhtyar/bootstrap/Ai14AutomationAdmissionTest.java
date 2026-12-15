package com.sakhtyar.bootstrap;

import static com.sakhtyar.bootstrap.Ai14AutomationPolicy.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.sakhtyar.agents.security.AgentDataAdmission;
import com.sakhtyar.casefile.application.CaseAccessService;
import com.sakhtyar.document.intelligence.DocumentIntelligenceJobService;
import com.sakhtyar.intelligence.api.IntelligenceController;
import com.sakhtyar.intelligence.api.IntelligenceDtos.*;
import com.sakhtyar.intelligence.application.ComponentRegistry;
import com.sakhtyar.intelligence.application.WorkflowExecutor;
import com.sakhtyar.intelligence.domain.IntelligenceComponent.*;
import com.sakhtyar.market.api.MarketDtos.MarketSummary;
import com.sakhtyar.market.application.MarketIntelligenceService;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.CancellationException;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.web.server.ResponseStatusException;

/** Synthetic dependencies only; actual SQL locking and rollback require disposable Postgres integration. */
class Ai14AutomationAdmissionTest {
    private final AgentDataAdmission admission=new AgentDataAdmission(mock(CaseAccessService.class));
    private final MarketIntelligenceService market=mock(MarketIntelligenceService.class);
    private final JdbcTemplate jdbc=mock(JdbcTemplate.class);
    private final WorkflowExecutor executor=mock(WorkflowExecutor.class);
    private final String scopeSql="select coalesce(nullif(current_setting('app.sakhtyar_scope',true),''),'REAL')";
    @BeforeEach void authorize(){auth("AGENT_USE","CASE_READ");}
    @AfterEach void clear(){SecurityContextHolder.clearContext();}
    private void auth(String... codes){SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("synthetic-actor",null,Arrays.stream(codes).map(SimpleGrantedAuthority::new).toList()));}
    private ComponentContext context(){return new ComponentContext("synthetic",artifact(new Target(Definition.MARKET_FRESHNESS,null,"Tehran",30)),Map.of());}
    private Ai14MarketFreshnessComponent component(boolean enabled){return new Ai14MarketFreshnessComponent(market,admission,jdbc,enabled);}
    private MarketSummary summary(long count,Instant latest){return new MarketSummary("Tehran",null,null,null,30,count,null,null,null,null,null,latest,null,"SYNTHETIC");}
    private ExecuteWorkflowRequest request(String id,String component){return new ExecuteWorkflowRequest(id,"1",List.of(new StepRequest("a",component,List.of())),"synthetic",Map.of());}
    @Test void genericRouteRejectsReservedNamespace(){var controller=new IntelligenceController(mock(ComponentRegistry.class),executor);assertThrows(ResponseStatusException.class,()->controller.execute(request(PREFIX+"injected","document-review-gate")));verifyNoInteractions(executor);}
    @Test void genericRouteRejectsReservedComponent(){var controller=new IntelligenceController(mock(ComponentRegistry.class),executor);assertThrows(ResponseStatusException.class,()->controller.execute(request("legacy","ai14-market-freshness")));verifyNoInteractions(executor);}
    @Test void existingGenericRoutePreserved(){var controller=new IntelligenceController(mock(ComponentRegistry.class),executor);var r=request("legacy","document-review-gate");controller.execute(r);verify(executor).execute(r);}
    @Test void disabledBeforeDatabase(){assertThrows(CancellationException.class,()->component(false).execute(context()));verifyNoInteractions(jdbc,market);}
    @Test void testerDeniedBeforeDatabase(){auth("ROLE_TESTER","AGENT_USE","CASE_READ");assertThrows(ResponseStatusException.class,()->component(true).execute(context()));verifyNoInteractions(jdbc,market);}
    @Test void explicitCaseReadRequired(){auth("AGENT_USE");assertThrows(SecurityException.class,()->component(true).execute(context()));verifyNoInteractions(jdbc,market);}
    @Test void nonRealDatabaseScopeDenied(){when(jdbc.queryForObject(scopeSql,String.class)).thenReturn("TEST");assertThrows(SecurityException.class,()->component(true).execute(context()));verifyNoInteractions(market);}
    @Test void freshSyntheticMarket(){when(jdbc.queryForObject(scopeSql,String.class)).thenReturn("REAL");when(market.summary("Tehran",null,null,null,30)).thenReturn(summary(1,Instant.now().minusSeconds(1)));var r=component(true).execute(context());assertEquals(Outcome.COMPLETED,r.outcome());assertEquals(Map.of("freshness","FRESH"),r.metrics());}
    @Test void missingSyntheticMarket(){when(jdbc.queryForObject(scopeSql,String.class)).thenReturn("REAL");when(market.summary("Tehran",null,null,null,30)).thenReturn(summary(0,null));assertEquals(Outcome.NEEDS_INPUT,component(true).execute(context()).outcome());}
    @Test void staleSyntheticMarket(){when(jdbc.queryForObject(scopeSql,String.class)).thenReturn("REAL");when(market.summary("Tehran",null,null,null,30)).thenReturn(summary(1,Instant.now().minusSeconds(172800)));assertEquals(Outcome.PARTIAL,component(true).execute(context()).outcome());}
    @Test void catalogDefaultsOffAndHasNoExternalEffects(){var service=new Ai14AutomationService(jdbc,mock(PlatformTransactionManager.class),executor,admission,mock(DocumentIntelligenceJobService.class),false);var c=service.catalog();assertFalse(c.enabled());assertFalse(c.schedulerEnabled());assertFalse(c.externalEffectsEnabled());verifyNoInteractions(jdbc,executor);}
    @Test void anonymousCatalogDenied(){SecurityContextHolder.clearContext();var service=new Ai14AutomationService(jdbc,mock(PlatformTransactionManager.class),executor,admission,mock(DocumentIntelligenceJobService.class),false);assertThrows(ResponseStatusException.class,service::catalog);verifyNoInteractions(jdbc,executor);}
}
