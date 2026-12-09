package com.sakhtyar.agents.provider.ollama;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.ObjectMapper;
import com.sakhtyar.agents.provider.AiModelProvider.AiModelRequest;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class LegacyLocalAdmissionTest {
    private final RestClient client=mock(RestClient.class);
    private final OllamaProperties props=new OllamaProperties();
    private OllamaAiModelProvider provider(){return new OllamaAiModelProvider(client,new ObjectMapper(),props,null);}
    private void auth(){SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("synthetic","",List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));}
    @AfterEach void clear(){SecurityContextHolder.clearContext();}
    @Test void anonymousHealthAndGenerationDenied(){var p=provider();assertFalse(p.available());assertThrows(SecurityException.class,()->p.generate(new AiModelRequest("s","u",Map.of())));verifyNoInteractions(client);}
    @Test void nonLoopbackDenied(){auth();props.setBaseUrl("https://example.invalid");var p=provider();assertFalse(p.available());assertThrows(SecurityException.class,()->p.generate(new AiModelRequest("s","u",Map.of())));verifyNoInteractions(client);}
    @Test void cloudModelDenied(){auth();props.setBaseUrl("http://127.0.0.1:11434");props.setModel("synthetic-cloud");assertFalse(provider().available());verifyNoInteractions(client);}
    @Test void nonLoopbackLifecycleDoesNotStart(){props.setBaseUrl("http://example.invalid:11434");var manager=new OllamaProcessManager(new com.sakhtyar.agents.provider.AiProperties(),props,null,new ObjectMapper());assertFalse(manager.apiReachable());manager.start();assertFalse(manager.isRunning());assertFalse(manager.ownsProcess());}
    @Test void disabledAiLifecycleDoesNotStart(){var ai=new com.sakhtyar.agents.provider.AiProperties();ai.setEnabled(false);var manager=new OllamaProcessManager(ai,props,null,new ObjectMapper());assertFalse(manager.apiReachable());manager.start();assertFalse(manager.isRunning());}
}
