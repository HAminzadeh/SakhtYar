package com.sakhtyar.agents.provider.ollama;
import com.sakhtyar.agents.provider.AiProperties;
import com.sakhtyar.agents.provider.AiModelProvider.AiModelRequest;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;
class OllamaRuntimeBridgeTest {
    private HttpServer stub; private AiProperties ai; private OllamaProperties properties; private OllamaPerformanceTuner tuner;
    private final AtomicInteger chatCalls=new AtomicInteger(), healthCalls=new AtomicInteger();
    private volatile boolean remote;
    @BeforeEach void start() throws Exception {
        stub=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        ai=new AiProperties(); properties=new OllamaProperties();
        properties.setBaseUrl("http://127.0.0.1:"+stub.getAddress().getPort());properties.setModel("synthetic-only");properties.setNumThreads(2);
        tuner=new OllamaPerformanceTuner(properties);
        stub.createContext("/api/tags",ex->{try(ex){healthCalls.incrementAndGet();byte[] data=(remote?"{\"models\":[{\"name\":\"synthetic-only\",\"remote_host\":\"synthetic\"}]}":"{\"models\":[{\"name\":\"synthetic-only\"}]}").getBytes(StandardCharsets.UTF_8);ex.sendResponseHeaders(200,data.length);ex.getResponseBody().write(data);}});
        stub.createContext("/api/chat",ex->{try(ex){chatCalls.incrementAndGet();ex.getRequestBody().readAllBytes();byte[] data=new ObjectMapper().writeValueAsBytes(Map.of("model","synthetic-only","created_at","2026-11-30T00:00:00Z","message",Map.of("role","assistant","content","{\"intent\":\"PROPERTY_ANALYSIS\",\"parameters\":{}}"),"done",true,"done_reason","stop","prompt_eval_count",7,"eval_count",3));ex.getResponseHeaders().set("Content-Type","application/json");ex.sendResponseHeaders(200,data.length);ex.getResponseBody().write(data);}});
        stub.start();
    }
    @AfterEach void stop(){SecurityContextHolder.clearContext();if(stub!=null)stub.stop(0);}
    private void authenticate(String role){SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("synthetic","",List.of(new SimpleGrantedAuthority(role))));}
    private OllamaRuntimeBridge bridge(String transport,boolean attested){return new OllamaRuntimeBridge(ai,properties,tuner,transport,attested);}
    private OllamaAiModelProvider provider(OllamaRuntimeBridge b){var p=new OllamaAiModelProvider(RestClient.builder().baseUrl(properties.getBaseUrl()).build(),new ObjectMapper(),properties,tuner);p.setRuntimeBridge(b);return p;}
    @Test void existingProviderIdentityAndNewTransport(){authenticate("ROLE_ADMIN");var p=provider(bridge("langchain4j",true));assertEquals("ollama",p.providerId());assertTrue(p.available());var out=com.sakhtyar.agents.provider.Ai12SyntheticPermit.generate(p,new AiModelRequest("synthetic","synthetic",Map.of()));assertEquals("PROPERTY_ANALYSIS",out.structuredData().get("intent"));assertEquals(7L,out.inputTokens());assertEquals(1,chatCalls.get());assertEquals(2,healthCalls.get());}
    @Test void legacyDefaultNoAttestation(){assertTrue(bridge("legacy",false).legacyAllowed());assertEquals(0,chatCalls.get());}
    @Test void invalidTransportFailsStartup(){assertThrows(IllegalStateException.class,()->bridge("typo",true));}
    @Test void missingAttestationFailsStartup(){assertThrows(IllegalStateException.class,()->bridge("langchain4j",false));}
    @Test void noCloudRequired(){properties.setNoCloud(false);assertThrows(IllegalStateException.class,()->bridge("langchain4j",true));}
    @Test void rejectsTester(){authenticate("ROLE_TESTER");var p=provider(bridge("langchain4j",true));assertFalse(p.available());assertThrows(SecurityException.class,()->p.generate(new AiModelRequest("synthetic","synthetic",Map.of())));assertEquals(0,healthCalls.get());assertEquals(0,chatCalls.get());}
    @Test void rejectsAnonymous(){var p=provider(bridge("langchain4j",true));assertFalse(p.available());assertThrows(SecurityException.class,()->p.generate(new AiModelRequest("synthetic","synthetic",Map.of())));assertEquals(0,healthCalls.get());assertEquals(0,chatCalls.get());}
    @Test void disabledNoCalls(){authenticate("ROLE_ADMIN");ai.setEnabled(false);var p=provider(bridge("langchain4j",false));assertFalse(p.available());assertThrows(SecurityException.class,()->p.generate(new AiModelRequest("synthetic","synthetic",Map.of())));assertEquals(0,healthCalls.get());assertEquals(0,chatCalls.get());}
    @Test void rejectsRemoteMetadata(){authenticate("ROLE_ADMIN");remote=true;assertFalse(provider(bridge("langchain4j",true)).available());assertEquals(1,healthCalls.get());assertEquals(0,chatCalls.get());}
    @Test void parsesKeepAlive(){assertEquals(-1,OllamaRuntimeBridge.parseKeepAlive("-1"));assertEquals(300,OllamaRuntimeBridge.parseKeepAlive("5m"));assertEquals(7200,OllamaRuntimeBridge.parseKeepAlive("2h"));assertThrows(IllegalArgumentException.class,()->OllamaRuntimeBridge.parseKeepAlive("invalid"));}
    @Test void directCallRejectsRemoteMetadata(){authenticate("ROLE_ADMIN");remote=true;var p=provider(bridge("langchain4j",true));assertThrows(com.sakhtyar.airuntime.api.ChatFailure.class,()->com.sakhtyar.agents.provider.Ai12SyntheticPermit.generate(p,new AiModelRequest("synthetic","synthetic",Map.of())));assertEquals(1,healthCalls.get());assertEquals(0,chatCalls.get());}
    @Test void directProviderAndBridgeDeniedBeforeIo(){authenticate("ROLE_ADMIN");var b=bridge("langchain4j",true);var p=provider(b);assertThrows(SecurityException.class,()->p.generate(new AiModelRequest("synthetic","synthetic",Map.of())));assertThrows(SecurityException.class,()->b.chat("synthetic","synthetic"));assertEquals(0,healthCalls.get());assertEquals(0,chatCalls.get());}
    @Test void springContextWiresSingleProvider(){
        authenticate("ROLE_ADMIN");
        try(var ctx=new org.springframework.context.annotation.AnnotationConfigApplicationContext()){
            ctx.getEnvironment().getPropertySources().addFirst(new org.springframework.core.env.MapPropertySource("synthetic",Map.of("app.ai.ollama.transport","langchain4j","app.ai.ollama.daemon-no-cloud-attested","true")));
            ctx.registerBean(AiProperties.class,()->ai);ctx.registerBean(OllamaProperties.class,()->properties);
            ctx.registerBean(OllamaPerformanceTuner.class,()->tuner);ctx.registerBean(ObjectMapper.class,(java.util.function.Supplier<ObjectMapper>) ObjectMapper::new);
            ctx.registerBean("ollamaRestClient",RestClient.class,()->RestClient.builder().baseUrl(properties.getBaseUrl()).build());
            ctx.register(OllamaRuntimeBridge.class,OllamaAiModelProvider.class);ctx.refresh();
            assertEquals(1,ctx.getBeansOfType(com.sakhtyar.agents.provider.AiModelProvider.class).size());
            var p=ctx.getBean(OllamaAiModelProvider.class);assertTrue(p.available());
            assertEquals("PROPERTY_ANALYSIS",com.sakhtyar.agents.provider.Ai12SyntheticPermit.generate(p,new AiModelRequest("synthetic","synthetic",Map.of())).structuredData().get("intent"));
            assertEquals(1,chatCalls.get());
        }
    }
}
