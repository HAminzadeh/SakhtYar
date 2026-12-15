package com.sakhtyar.agents.provider;

import com.sakhtyar.airuntime.api.ChatFailure;
import java.net.URI;
import java.util.*;
import java.util.concurrent.CancellationException;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class AiExecutionAdmissionTest {
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final AiModelProvider primary = mock(AiModelProvider.class), backup = mock(AiModelProvider.class);
    private final AiModelProvider.AiModelRequest request = new AiModelProvider.AiModelRequest("synthetic", "synthetic", Map.of());
    private final AiModelProvider.AiModelResponse response = new AiModelProvider.AiModelResponse("{}", Map.of(), "synthetic", 1, 1);
    private AiGateway gateway;

    private static void authenticate(String name, String... roles) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(name, "", java.util.stream.Stream.concat(Arrays.stream(roles),java.util.stream.Stream.of("AGENT_USE")).distinct().map(SimpleGrantedAuthority::new).toList()));
    }
    @BeforeEach void setup() {
        authenticate("caller", "ROLE_USER");
        for (var p : List.of(primary, backup)) {
            String code = p == primary ? "ollama" : "backup";
            when(p.providerId()).thenReturn(code);
            when(p.modelId()).thenReturn("synthetic");
            when(p.routingProfile()).thenReturn(Optional.of(new AiRoutingPolicy.RuntimeProfile("synthetic", URI.create("http://127.0.0.1:11434"), 4096, 128, 1000, true, false, false)));
            when(p.available()).thenReturn(true);
            when(p.generate(request)).thenReturn(response);
            when(jdbc.queryForList(anyString(), eq("synthetic"), eq(code))).thenReturn(List.of(Map.of(
                    "provider_id", UUID.randomUUID(), "model_id", UUID.randomUUID(), "provider_model_id", "synthetic",
                    "provider_enabled", true, "model_enabled", true, "environment", "LOCAL", "lifecycle_status", "ACTIVE", "supports_json", true)));
        }
        when(jdbc.queryForList(anyString(), eq("PERSIAN"))).thenReturn(List.of(Map.of("route_id",UUID.randomUUID(),"revision",1L,"enabled", true,
                "routing_strategy", "PRIMARY_FALLBACK", "primary_provider", "ollama", "fallback_provider", "backup")));
        gateway = new AiGateway(jdbc, new AiModelRegistry(new AiProperties(), List.of(primary, backup)));
    }
    @AfterEach void clear() { SecurityContextHolder.clearContext(); Thread.interrupted(); }
    private Optional<AiGateway.GatewayExecution> run() { return gateway.generate("PERSIAN", request); }
    private void noFallback() { verify(backup, never()).available(); verify(backup, never()).generate(any()); }
    private void noUsageWrite() {
        assertFalse(mockingDetails(jdbc).getInvocations().stream().anyMatch(i -> i.getMethod().getName().equals("update")));
    }
    @Test void unchangedCallerSucceeds() { assertTrue(run().isPresent()); noFallback(); }
    @Test void identityChangedDuringHealthRejectsBeforeGeneration() {
        when(primary.available()).thenAnswer(i -> { authenticate("other", "ROLE_USER"); return true; });
        assertThrows(SecurityException.class, this::run); verify(primary, never()).generate(any()); noFallback(); noUsageWrite();
    }
    @Test void sameNameReplacementAfterHealthAlsoRejected() {
        when(primary.available()).thenAnswer(i -> { authenticate("caller", "ROLE_USER"); return true; });
        assertThrows(SecurityException.class, this::run); verify(primary, never()).generate(any()); noFallback(); noUsageWrite();
    }
    @Test void roleChangedAfterGenerationRejectsResponse() {
        when(primary.generate(request)).thenAnswer(i -> { authenticate("caller", "ROLE_ADMIN"); return response; });
        assertThrows(SecurityException.class, this::run); verify(primary, times(1)).generate(request); noFallback(); noUsageWrite();
    }
    @Test void transientErrorWithChangedCallerNeverFallsBack() {
        when(primary.generate(request)).thenAnswer(i -> { authenticate("other", "ROLE_USER"); throw new ChatFailure(ChatFailure.Code.RATE_LIMIT); });
        assertThrows(SecurityException.class, this::run); verify(primary, times(1)).generate(request); noFallback(); noUsageWrite();
    }
    @Test void clearedContextAfterGenerationRejectsResponse() {
        when(primary.generate(request)).thenAnswer(i -> { SecurityContextHolder.clearContext(); return response; });
        assertThrows(SecurityException.class, this::run); noFallback(); noUsageWrite();
    }
    @Test void interruptionAfterGenerationRejectsResponseAndReleasesCapacity() {
        when(primary.generate(request)).thenAnswer(i -> { Thread.currentThread().interrupt(); return response; });
        assertThrows(CancellationException.class, this::run); noFallback(); noUsageWrite();
        Thread.interrupted(); doReturn(response).when(primary).generate(request); assertTrue(run().isPresent());
    }
    @Test void dualAdminTesterDeniedAtEntry() {
        authenticate("caller", "ROLE_ADMIN", "ROLE_TESTER");
        assertThrows(SecurityException.class, this::run); verifyNoInteractions(jdbc); verify(primary, never()).available(); noFallback();
    }
}
