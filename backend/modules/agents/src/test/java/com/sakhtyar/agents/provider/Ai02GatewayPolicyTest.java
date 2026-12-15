package com.sakhtyar.agents.provider;
import java.net.URI;
import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import com.sakhtyar.airuntime.api.ChatFailure;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
class Ai02GatewayPolicyTest {
    private final JdbcTemplate jdbc=mock(JdbcTemplate.class);
    private final AiProperties properties=new AiProperties();
    private final AiModelProvider primary=mock(AiModelProvider.class), backup=mock(AiModelProvider.class);
    private final UUID modelId=UUID.randomUUID(), routeId=UUID.randomUUID();
    private final AiModelProvider.AiModelRequest request=new AiModelProvider.AiModelRequest("synthetic","synthetic",Map.of());
    private final AiModelProvider.AiModelResponse response=new AiModelProvider.AiModelResponse("{}",Map.of(),"synthetic",1,1);
    private AiGateway gateway;
    static void authenticate(){SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("synthetic","",List.of(new SimpleGrantedAuthority("ROLE_USER"),new SimpleGrantedAuthority("AGENT_USE"))));}
    @BeforeEach void setup(){authenticate();for(var p:List.of(primary,backup)){
        when(p.providerId()).thenReturn(p==primary?"ollama":"backup");when(p.modelId()).thenReturn("synthetic");
        when(p.routingProfile()).thenReturn(Optional.of(new AiRoutingPolicy.RuntimeProfile("synthetic",URI.create("http://127.0.0.1:11434"),4096,128,1000,true,false,false)));
        when(p.available()).thenReturn(true);when(p.generate(request)).thenReturn(response);
    }
    gateway=new AiGateway(jdbc,new AiModelRegistry(properties,List.of(primary,backup)));
    route(Map.of("primary_provider","ollama"));catalog("ollama",Map.of());catalog("backup",Map.of());}
    @AfterEach void clear(){SecurityContextHolder.clearContext();Thread.interrupted();}
    void route(Map<String,Object> fields){var row=new HashMap<String,Object>(Map.of("route_id",routeId,"revision",1L,"enabled",true,"routing_strategy","PRIMARY_FALLBACK","primary_provider","ollama"));row.putAll(fields);when(jdbc.queryForList(anyString(),eq("PERSIAN"))).thenReturn(List.of(row));}
    void catalog(String p,Map<String,Object> fields){var row=new HashMap<String,Object>(Map.of("provider_id",UUID.randomUUID(),"model_id",modelId,"provider_model_id","synthetic","provider_enabled",true,"model_enabled",true,"environment","LOCAL","lifecycle_status","ACTIVE","supports_json",true));row.putAll(fields);when(jdbc.queryForList(anyString(),eq("synthetic"),eq(p))).thenReturn(List.of(row));}
    Optional<AiGateway.GatewayExecution> run(){return gateway.generate("PERSIAN",request);}
    @Test void disabledRouteNoDefault(){route(Map.of("enabled",false));assertTrue(run().isEmpty());verify(primary,never()).available();}
    @Test void disabledProvider(){catalog("ollama",Map.of("provider_enabled",false));assertTrue(run().isEmpty());verify(primary,never()).available();}
    @Test void disabledModel(){catalog("ollama",Map.of("model_enabled",false));assertTrue(run().isEmpty());verify(primary,never()).available();}
    @Test void explicitWrongModel(){route(Map.of("primary_model_id",UUID.randomUUID()));assertTrue(run().isEmpty());verify(primary,never()).available();}
    @Test void unknownCatalogueNoExecution(){when(jdbc.queryForList(anyString(),eq("synthetic"),eq("ollama"))).thenReturn(List.of());assertTrue(run().isEmpty());verify(primary,never()).available();}
    @Test void defaultAlsoRequiresCatalogue(){when(jdbc.queryForList(anyString(),eq("PERSIAN"))).thenReturn(List.of());catalog("ollama",Map.of("model_enabled",false));assertTrue(run().isEmpty());verify(primary,never()).available();}
    @Test void unsupportedCapability(){route(Map.of("require_tools",true));assertTrue(run().isEmpty());verify(primary,never()).available();}
    @Test void costCapFailsClosed(){route(Map.of("max_cost_per_request",new BigDecimal("1.00")));assertTrue(run().isEmpty());verify(primary,never()).available();}
    @Test void cloudFallbackNotCalled(){route(Map.of("fallback_provider","backup"));when(primary.available()).thenReturn(false);catalog("backup",Map.of("environment","CLOUD"));assertTrue(run().isEmpty());verify(backup,never()).available();}
    @Test void canaryNotEnabledWithoutApproval(){route(Map.of("canary_provider","backup","canary_weight_percent",100));assertEquals("ollama",run().orElseThrow().provider());verify(backup,never()).available();}
    @Test void typedRateLimitMayFallback(){route(Map.of("fallback_provider","backup"));when(primary.generate(request)).thenThrow(new ChatFailure(ChatFailure.Code.RATE_LIMIT));assertTrue(run().orElseThrow().fallbackUsed());verify(primary,times(1)).generate(request);verify(backup,times(1)).generate(request);}
    @Test void typedAuthenticationNoFallback(){route(Map.of("fallback_provider","backup"));when(primary.generate(request)).thenThrow(new ChatFailure(ChatFailure.Code.AUTHENTICATION));assertThrows(ChatFailure.class,this::run);verify(backup,never()).available();}
    @Test void noAuthenticationNoCalls(){SecurityContextHolder.clearContext();assertThrows(SecurityException.class,this::run);verifyNoInteractions(jdbc);verify(primary,never()).available();}
    @Test void wrongResponseModelNoFallback(){route(Map.of("fallback_provider","backup"));when(primary.generate(request)).thenReturn(new AiModelProvider.AiModelResponse("{}",Map.of(),"different",1,1));assertThrows(IllegalStateException.class,this::run);verify(backup,never()).available();}
    @Test void repeatedProviderNoSecondCall(){route(Map.of("fallback_provider"," OLLAMA ","fallback_model_id",modelId));catalog("OLLAMA",Map.of());when(primary.available()).thenReturn(false);assertTrue(run().isEmpty());verify(primary,times(1)).available();}
    @Test void breakerAfterThreeFailures(){when(primary.available()).thenReturn(false);for(int i=0;i<4;i++)assertTrue(run().isEmpty());verify(primary,times(3)).available();}
    @Test void capacityIsReleasedAndRejectsConcurrentCall() throws Exception {
        var entered=new CountDownLatch(1);var release=new CountDownLatch(1);
        when(primary.generate(request)).thenAnswer(inv->{entered.countDown();if(!release.await(5,TimeUnit.SECONDS))throw new IllegalStateException("synthetic timeout");return response;});
        var pool=Executors.newSingleThreadExecutor();try{var f=pool.submit(()->{authenticate();try{return run();}finally{SecurityContextHolder.clearContext();}});assertTrue(entered.await(5,TimeUnit.SECONDS));assertThrows(IllegalStateException.class,this::run);release.countDown();assertTrue(f.get(5,TimeUnit.SECONDS).isPresent());assertTrue(run().isPresent());}finally{release.countDown();pool.shutdownNow();}
    }
    @Test void previewAdminNoNetworkOrUsage(){SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("synthetic-admin","",List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));var p=gateway.preview("PERSIAN",200);assertEquals("ELIGIBLE",p.targets().getFirst().decision());verify(primary,never()).available();verify(primary,never()).generate(any());assertFalse(mockingDetails(jdbc).getInvocations().stream().anyMatch(i->i.getMethod().getName().equals("update")));}
    @Test void previewNonAdminDenied(){assertThrows(SecurityException.class,()->gateway.preview("PERSIAN",200));verifyNoInteractions(jdbc);}
    @Test void duplicateRouteFailsClosed(){when(jdbc.queryForList(anyString(),eq("PERSIAN"))).thenReturn(List.of(Map.of("enabled",false),Map.of("enabled",true)));assertThrows(IllegalStateException.class,this::run);verify(primary,never()).available();}
}
