package com.sakhtyar.agents.provider;
import java.net.URI;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class AiConfigurationDriftTest {
    private final JdbcTemplate jdbc=mock(JdbcTemplate.class);
    private final AiModelProvider p=mock(AiModelProvider.class), backup=mock(AiModelProvider.class);
    private final AiModelProvider.AiModelRequest request=new AiModelProvider.AiModelRequest("synthetic","synthetic",Map.of());
    private final AiModelProvider.AiModelResponse response=new AiModelProvider.AiModelResponse("{}",Map.of(),"synthetic",1,1);
    private final UUID routeId=UUID.randomUUID();
    private final Map<String,Object> route=Map.of("route_id",routeId,"revision",1L,"enabled",true,"routing_strategy","PRIMARY_FALLBACK","primary_provider","ollama","fallback_provider","backup");
    private final Map<String,Object> model=Map.of("provider_id",UUID.randomUUID(),"model_id",UUID.randomUUID(),"provider_model_id","synthetic","provider_enabled",true,"model_enabled",true,"environment","LOCAL","lifecycle_status","ACTIVE","supports_json",true);
    private AiGateway gateway;
    @BeforeEach void setup(){
      SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("synthetic","",List.of(new SimpleGrantedAuthority("ROLE_USER"),new SimpleGrantedAuthority("AGENT_USE"))));
      when(p.providerId()).thenReturn("ollama");when(backup.providerId()).thenReturn("backup");when(p.modelId()).thenReturn("synthetic");
      when(p.routingProfile()).thenReturn(Optional.of(new AiRoutingPolicy.RuntimeProfile("synthetic",URI.create("http://127.0.0.1:11434"),4096,128,1000,true,false,false)));
      when(p.available()).thenReturn(true);when(p.generate(request)).thenReturn(response);
      when(jdbc.queryForList(anyString())).thenReturn(List.of());when(jdbc.queryForList(anyString(),eq("PERSIAN"))).thenReturn(List.of(route));
      when(jdbc.queryForList(anyString(),eq("synthetic"),eq("ollama"))).thenReturn(List.of(model));
      gateway=new AiGateway(jdbc,new AiModelRegistry(new AiProperties(),List.of(p,backup)));
    }
    @AfterEach void clear(){SecurityContextHolder.clearContext();}
    private Optional<AiGateway.GatewayExecution> run(){return gateway.generate("PERSIAN",request);}
    @Test void unchangedConfigSucceeds(){assertTrue(run().isPresent());verify(p).generate(request);}
    @Test void routeChangedAfterHealthStopsBeforeSend(){when(p.available()).thenAnswer(i->{when(jdbc.queryForList(anyString(),eq("PERSIAN"))).thenReturn(List.of(Map.of("route_id",routeId,"revision",2L,"enabled",false)));return true;});assertThrows(IllegalStateException.class,this::run);verify(p,never()).generate(any());verify(backup,never()).available();}
    @Test void modelChangedAfterHealthStopsBeforeSend(){when(p.available()).thenAnswer(i->{when(jdbc.queryForList(anyString(),eq("synthetic"),eq("ollama"))).thenReturn(List.of());return true;});assertThrows(IllegalStateException.class,this::run);verify(p,never()).generate(any());}
    @Test void routeChangedAfterSendRejectsResponse(){when(p.generate(request)).thenAnswer(i->{when(jdbc.queryForList(anyString(),eq("PERSIAN"))).thenReturn(List.of(Map.of("route_id",routeId,"revision",2L,"enabled",false)));return response;});assertThrows(IllegalStateException.class,this::run);verify(p).generate(request);verify(backup,never()).available();}
    @Test void budgetConfiguredBeforeSendBlocks(){when(p.available()).thenAnswer(i->{when(jdbc.queryForList(anyString())).thenReturn(List.of(Map.of("id",UUID.randomUUID())));return true;});assertThrows(IllegalStateException.class,this::run);verify(p,never()).generate(any());verify(backup,never()).available();}
    @Test void budgetPreviewExplainsBlockWithoutExecution(){SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("synthetic-admin","",List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));when(jdbc.queryForList(anyString())).thenReturn(List.of(Map.of("id",UUID.randomUUID())));assertEquals("BUDGET_RESERVATION_REQUIRED",gateway.preview("PERSIAN",200).targets().getFirst().decision());verify(p,never()).available();verify(p,never()).generate(any());}
}
