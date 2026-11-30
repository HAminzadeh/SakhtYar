package com.sakhtyar.airuntime.external;
import com.sakhtyar.airuntime.api.*;
import dev.langchain4j.http.client.*;
import dev.langchain4j.http.client.sse.*;
import dev.langchain4j.exception.HttpException;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;
class ExternalChatContractTest {
    private final ObjectMapper mapper=new ObjectMapper();
    private final AtomicInteger calls=new AtomicInteger(), secretReads=new AtomicInteger();
    private HttpRequest received;
    private int status=200;
    private String answer="synthetic-ok";
    private ExternalModelSettings settings(ExternalModelSettings.Provider p,boolean enabled){
        String uri=switch(p){
            case OPENAI -> "https://api.openai.com/v1";
            case ANTHROPIC -> "https://api.anthropic.com/v1";
            case GEMINI -> "https://generativelanguage.googleapis.com/v1beta/openai";
            case AZURE_OPENAI -> "https://synthetic.openai.azure.com/openai/v1";
            case MISTRAL -> "https://api.mistral.ai/v1";
            case DEEPSEEK -> "https://api.deepseek.com";
            case VLLM -> "http://127.0.0.1:12345/v1";
        };
        return new ExternalModelSettings(p,URI.create(uri),"synthetic-model",128,Duration.ofSeconds(3),enabled);
    }
    private ExternalChatAdapter adapter(ExternalModelSettings s,ExternalEgressAdmission policy){
        return new ExternalChatAdapter(s,policy,k->{secretReads.incrementAndGet();assertEquals(s.provider().secretEnv(),k);return "synthetic-key";},check->new HttpClientBuilder(){
            private Duration c,r;
            public Duration connectTimeout(){return c;} public Duration readTimeout(){return r;}
            public HttpClientBuilder connectTimeout(Duration v){c=v;return this;}
            public HttpClientBuilder readTimeout(Duration v){r=v;return this;}
            public HttpClient build(){return new HttpClient(){
                public SuccessfulHttpResponse execute(HttpRequest req){
                    check.run(); calls.incrementAndGet(); received=req;
                    if(status==-1)throw new dev.langchain4j.exception.TimeoutException("synthetic-timeout");
                    if(status==-2)throw new IllegalStateException("synthetic-connection");
                    if(status==-3)return SuccessfulHttpResponse.builder().statusCode(200).headers(Map.of("Content-Type",List.of("application/json"))).body("not-json").build();
                    if(status!=200)throw new HttpException(status,"synthetic-error");
                    String result=s.provider()==ExternalModelSettings.Provider.ANTHROPIC?
                        mapper.writeValueAsString(Map.of("id","msg_synthetic","type","message","role","assistant","model",s.model(),
                            "content",List.of(Map.of("type","text","text",answer)),"stop_reason","end_turn","usage",Map.of("input_tokens",7,"output_tokens",3))):
                        mapper.writeValueAsString(Map.of("id","chatcmpl-synthetic","object","chat.completion","created",1,"model",s.model(),
                            "choices",List.of(Map.of("index",0,"message",Map.of("role","assistant","content",answer),"finish_reason","stop")),
                            "usage",Map.of("prompt_tokens",7,"completion_tokens",3,"total_tokens",10)));
                    return SuccessfulHttpResponse.builder().statusCode(200).headers(Map.of("Content-Type",List.of("application/json"))).body(result).build();
                }
                public void execute(HttpRequest req,ServerSentEventParser p,ServerSentEventListener l){throw new AssertionError("unexpected stream");}
            };}
        });
    }
    private ChatInput input(){return new ChatInput("synthetic system","synthetic user",ChatInput.OutputMode.TEXT);}
    private void wire(ExternalModelSettings.Provider p){
        var s=settings(p,true); var result=adapter(s,(a,b)->{}).chat(input());
        assertEquals("synthetic-ok",result.text());assertEquals(7,result.inputTokens());assertEquals(3,result.outputTokens());
        assertEquals(s.chatUri().toString(),received.url());assertEquals(HttpMethod.POST,received.method());
        var body=mapper.readTree(received.body());assertEquals("synthetic-model",body.path("model").asText());
        assertTrue(received.body().contains("synthetic user"));assertTrue(received.body().contains("synthetic system"));
        assertFalse(received.body().contains("synthetic-key"));
        assertTrue(received.headers().entrySet().stream().anyMatch(e->e.getValue().stream().anyMatch(v->v.contains("synthetic-key"))));
        assertEquals(1,calls.get());assertEquals(1,secretReads.get());
    }
    @Test void openAi(){wire(ExternalModelSettings.Provider.OPENAI);}
    @Test void anthropic(){wire(ExternalModelSettings.Provider.ANTHROPIC);}
    @Test void gemini(){wire(ExternalModelSettings.Provider.GEMINI);}
    @Test void azure(){wire(ExternalModelSettings.Provider.AZURE_OPENAI);}
    @Test void mistral(){wire(ExternalModelSettings.Provider.MISTRAL);}
    @Test void deepseek(){wire(ExternalModelSettings.Provider.DEEPSEEK);}
    @Test void vllm(){wire(ExternalModelSettings.Provider.VLLM);}
    @Test void disabledBeforeSecrets(){assertEquals(ChatFailure.Code.POLICY_DENIED,assertThrows(ChatFailure.class,()->adapter(settings(ExternalModelSettings.Provider.OPENAI,false),(a,b)->{}).chat(input())).code());assertEquals(0,secretReads.get());assertEquals(0,calls.get());}
    @Test void deniedBeforeSecrets(){assertEquals(ChatFailure.Code.POLICY_DENIED,assertThrows(ChatFailure.class,()->adapter(settings(ExternalModelSettings.Provider.OPENAI,true),(a,b)->{throw new SecurityException("private");}).chat(input())).code());assertEquals(0,secretReads.get());assertEquals(0,calls.get());}
    @Test void rejectsInvalidEndpoint(){assertThrows(ChatFailure.class,()->new ExternalModelSettings(ExternalModelSettings.Provider.OPENAI,URI.create("https://api.openai.com.evil.example/v1"),"test",128,Duration.ofSeconds(1),true));}
    @Test void rateLimitNoRetry(){status=429;assertEquals(ChatFailure.Code.RATE_LIMIT,assertThrows(ChatFailure.class,()->adapter(settings(ExternalModelSettings.Provider.OPENAI,true),(a,b)->{}).chat(input())).code());assertEquals(1,calls.get());}
    @Test void unauthorizedNoRetry(){status=401;assertEquals(ChatFailure.Code.AUTHENTICATION,assertThrows(ChatFailure.class,()->adapter(settings(ExternalModelSettings.Provider.OPENAI,true),(a,b)->{}).chat(input())).code());assertEquals(1,calls.get());}
    @Test void rejectsInvalidSchema(){answer="{\"intent\":\"WRONG\",\"parameters\":{}}";assertEquals(ChatFailure.Code.INVALID_RESPONSE,assertThrows(ChatFailure.class,()->adapter(settings(ExternalModelSettings.Provider.OPENAI,true),(a,b)->{}).chat(new ChatInput("synthetic","synthetic",ChatInput.OutputMode.PERSIAN_INTENT))).code());assertEquals(1,calls.get());}
    @Test void structuredOutput(){answer="{\"intent\":\"PROPERTY_ANALYSIS\",\"parameters\":{}}";assertEquals(answer,adapter(settings(ExternalModelSettings.Provider.OPENAI,true),(a,b)->{}).chat(new ChatInput("synthetic","synthetic",ChatInput.OutputMode.PERSIAN_INTENT)).text());}
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(ExternalModelSettings.Provider.class)
    void everyProviderRateLimit(ExternalModelSettings.Provider p){status=429;assertEquals(ChatFailure.Code.RATE_LIMIT,assertThrows(ChatFailure.class,()->adapter(settings(p,true),(a,b)->{}).chat(input())).code());assertEquals(1,calls.get());}
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(ExternalModelSettings.Provider.class)
    void everyProviderTimeout(ExternalModelSettings.Provider p){status=-1;assertThrows(ChatFailure.class,()->adapter(settings(p,true),(a,b)->{}).chat(input()));assertEquals(1,calls.get());}
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(ExternalModelSettings.Provider.class)
    void everyProviderConnectionFailure(ExternalModelSettings.Provider p){status=-2;assertThrows(ChatFailure.class,()->adapter(settings(p,true),(a,b)->{}).chat(input()));assertEquals(1,calls.get());}
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(ExternalModelSettings.Provider.class)
    void everyProviderMalformedWire(ExternalModelSettings.Provider p){status=-3;assertThrows(ChatFailure.class,()->adapter(settings(p,true),(a,b)->{}).chat(input()));assertEquals(1,calls.get());}
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(ExternalModelSettings.Provider.class)
    void everyProviderInvalidJson(ExternalModelSettings.Provider p){answer="[]";assertEquals(ChatFailure.Code.INVALID_RESPONSE,assertThrows(ChatFailure.class,()->adapter(settings(p,true),(a,b)->{}).chat(new ChatInput("synthetic","synthetic",ChatInput.OutputMode.JSON_OBJECT))).code());assertEquals(1,calls.get());}
}
