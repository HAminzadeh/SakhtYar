package com.sakhtyar.agents.provider;

import com.sakhtyar.agents.core.AgentTraceContext;
import com.sakhtyar.airuntime.api.ChatFailure;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.net.URI;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class GatewayObservabilityTest {
    private final JdbcTemplate jdbc=mock(JdbcTemplate.class);
    private final AiModelProvider primary=mock(AiModelProvider.class),backup=mock(AiModelProvider.class);
    private final UUID modelId=UUID.randomUUID(),routeId=UUID.randomUUID();
    private final AiModelProvider.AiModelRequest request=new AiModelProvider.AiModelRequest("synthetic","synthetic",Map.of());
    private final SimpleMeterRegistry meters=new SimpleMeterRegistry();
    private AiGateway gateway;
    @BeforeEach void setup(){
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("synthetic","",List.of(new SimpleGrantedAuthority("ROLE_USER"),new SimpleGrantedAuthority("AGENT_USE"))));
        for(var p:List.of(primary,backup)){
            String name=p==primary?"ollama":"backup";
            when(p.providerId()).thenReturn(name);when(p.modelId()).thenReturn("synthetic");
            when(p.routingProfile()).thenReturn(Optional.of(new AiRoutingPolicy.RuntimeProfile("synthetic",URI.create("http://127.0.0.1:11434"),4096,128,1000,true,false,false)));
            when(p.available()).thenReturn(true);when(p.generate(request)).thenReturn(new AiModelProvider.AiModelResponse("{}",Map.of(),"synthetic",1,1));
            var row=new HashMap<String,Object>(Map.of("provider_id",UUID.randomUUID(),"model_id",modelId,"provider_model_id","synthetic","provider_enabled",true,"model_enabled",true,"environment","LOCAL","lifecycle_status","ACTIVE","supports_json",true));
            when(jdbc.queryForList(anyString(),eq("synthetic"),eq(name))).thenReturn(List.of(row));
        }
        var row=new HashMap<String,Object>(Map.of("route_id",routeId,"revision",1L,"enabled",true,"routing_strategy","PRIMARY_FALLBACK","primary_provider","ollama","fallback_provider","backup"));
        when(jdbc.queryForList(anyString(),eq("PERSIAN"))).thenReturn(List.of(row));
        gateway=new AiGateway(jdbc,new AiModelRegistry(new AiProperties(),List.of(primary,backup)));gateway.setMeterRegistry(meters);
    }
    @AfterEach void clear(){SecurityContextHolder.clearContext();meters.close();Thread.interrupted();}
    private List<Object[]> rows(){return mockingDetails(jdbc).getInvocations().stream().filter(i->i.getMethod().getName().equals("update")).map(i->i.getArguments()).toList();}
    private static String correlation(Object[] row){return (String)row[row.length-1];}
    @Test void usageRowSharesServerCorrelation(){
        try(var trace=AgentTraceContext.openRequest()){
            String id=AgentTraceContext.correlationOrNew().toString();assertTrue(gateway.generate("PERSIAN",request).isPresent());assertEquals(1,rows().size());assertEquals(id,correlation(rows().getFirst()));assertInstanceOf(UUID.class,rows().getFirst()[1]);
        }
    }
    @Test void directCallsHaveSeparateCorrelation(){gateway.generate("PERSIAN",request);gateway.generate("PERSIAN",request);assertEquals(2,rows().size());assertNotEquals(correlation(rows().get(0)),correlation(rows().get(1)));}
    @Test void fallbackSharesRootButUsesDistinctAttempts(){
        when(primary.generate(request)).thenThrow(new ChatFailure(ChatFailure.Code.RATE_LIMIT));
        try(var trace=AgentTraceContext.openRequest()){
            String root=AgentTraceContext.correlationOrNew().toString();assertTrue(gateway.generate("PERSIAN",request).orElseThrow().fallbackUsed());assertEquals(2,rows().size());assertEquals(root,correlation(rows().get(0)));assertEquals(root,correlation(rows().get(1)));assertNotEquals(rows().get(0)[1],rows().get(1)[1]);
            assertEquals(1L,meters.get("sakhtyar.ai.route.attempt").tags("route","PRIMARY","fallback","false","outcome","FAILED").timer().count());
            assertEquals(1L,meters.get("sakhtyar.ai.route.attempt").tags("route","FALLBACK","fallback","true","outcome","SUCCESS").timer().count());
        }
    }
    @Test void invalidResponseDoesNotRetry(){
        when(primary.generate(request)).thenReturn(new AiModelProvider.AiModelResponse("{}",Map.of(),"wrong-model",1,1));
        assertThrows(IllegalStateException.class,()->gateway.generate("PERSIAN",request));verify(backup,never()).generate(any());assertEquals(1,rows().size());assertEquals(1L,meters.get("sakhtyar.ai.route.attempt").tags("route","PRIMARY","fallback","false","outcome","REJECTED").timer().count());
    }
    @Test void zeroTokensRemainUnprovenInMetrics(){
        when(primary.generate(request)).thenReturn(new AiModelProvider.AiModelResponse("{}",Map.of(),"synthetic",0,0));assertTrue(gateway.generate("PERSIAN",request).isPresent());assertEquals(1.0,meters.get("sakhtyar.ai.usage.reporting").tags("direction","input","evidence","NOT_PROVEN").counter().count());assertNull(meters.find("sakhtyar.ai.usage.reporting").tags("direction","input","evidence","POSITIVE_REPORTED").counter());
    }
    @Test void rejectedAdmissionDoesNotProbeOrCreateAttemptMeters(){SecurityContextHolder.clearContext();assertThrows(SecurityException.class,()->gateway.generate("PERSIAN",request));verifyNoInteractions(jdbc);verify(primary,never()).available();assertTrue(meters.getMeters().isEmpty());}
}
