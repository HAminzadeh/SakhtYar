package com.sakhtyar.agents.provider;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.net.URI;
import java.util.concurrent.CancellationException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class Ai01GatewayAdmissionTest {
    private static final AiModelProvider.AiModelRequest REQUEST =
            new AiModelProvider.AiModelRequest("synthetic system", "synthetic", Map.of());
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final AiProperties properties = new AiProperties();
    private final AiModelProvider primary = mock(AiModelProvider.class);
    private final AiModelProvider backup = mock(AiModelProvider.class);

    private AiGateway gateway() {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                "synthetic-user", "", List.of(new SimpleGrantedAuthority("ROLE_USER"),new SimpleGrantedAuthority("AGENT_USE"))));
        when(primary.providerId()).thenReturn("ollama");
        when(backup.providerId()).thenReturn("backup");
        when(primary.modelId()).thenReturn("synthetic-model");
        when(backup.modelId()).thenReturn("synthetic-model");
        var profile=new AiRoutingPolicy.RuntimeProfile("synthetic-model",URI.create("http://127.0.0.1:11434"),4096,128,1000,true,false,false);
        when(primary.routingProfile()).thenReturn(java.util.Optional.of(profile));
        when(backup.routingProfile()).thenReturn(java.util.Optional.of(profile));
        when(jdbc.queryForList(anyString(),eq("synthetic-model"),eq("ollama"))).thenReturn(List.of(model()));
        when(jdbc.queryForList(anyString(),eq("synthetic-model"),eq("backup"))).thenReturn(List.of(model()));
        return new AiGateway(jdbc, new AiModelRegistry(properties, List.of(primary, backup)));
    }
    private void route() {
        when(jdbc.queryForList(anyString(), eq("PERSIAN"))).thenReturn(List.of(
                Map.of("route_id",UUID.randomUUID(),"revision",1L,"enabled",true,"routing_strategy","PRIMARY_FALLBACK","primary_provider", "ollama", "fallback_provider", "backup")));
    }
    private Map<String,Object> model() {
        return Map.of("provider_id",UUID.randomUUID(),"model_id",UUID.randomUUID(),"provider_model_id","synthetic-model",
                "provider_enabled",true,"model_enabled",true,"lifecycle_status","ACTIVE","environment","LOCAL","supports_json",true);
    }
    private void noRoute() {
        when(jdbc.queryForList(anyString(), eq("PERSIAN"))).thenReturn(List.of());
    }
    private AiModelProvider.AiModelResponse response() {
        return new AiModelProvider.AiModelResponse("synthetic", Map.of(), "synthetic-model", 1, 1);
    }
    @AfterEach void clear() {
        SecurityContextHolder.clearContext();
        Thread.interrupted();
    }
    @Test void disabledStopsBeforeRouteLookupOrProviderHealth() {
        var gateway = gateway(); properties.setEnabled(false);
        assertTrue(gateway.generate("PERSIAN", REQUEST).isEmpty());
        verifyNoInteractions(jdbc);
        verify(primary, never()).available(); verify(primary, never()).generate(any());
        verify(backup, never()).available();
    }
    @Test void testerStopsBeforeAnyDatabaseOrProviderCall() {
        var gateway = gateway();
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                "synthetic-tester", "", List.of(new SimpleGrantedAuthority("ROLE_TESTER"))));
        assertThrows(SecurityException.class, () -> gateway.generate("PERSIAN", REQUEST));
        verifyNoInteractions(jdbc); verify(primary, never()).available(); verify(backup, never()).available();
    }
    @Test void interruptedStopsBeforeAnyLookup() {
        var gateway = gateway(); Thread.currentThread().interrupt();
        assertThrows(CancellationException.class, () -> gateway.generate("PERSIAN", REQUEST));
        verifyNoInteractions(jdbc); verify(primary, never()).available();
    }
    @Test void unavailableDefaultNeverGenerates() {
        var gateway = gateway(); noRoute(); when(primary.available()).thenReturn(false);
        assertTrue(gateway.generate("PERSIAN", REQUEST).isEmpty());
        verify(primary, never()).generate(any());
    }
    @Test void healthyDefaultSucceeds() {
        var gateway = gateway(); noRoute(); when(primary.available()).thenReturn(true);
        when(primary.generate(REQUEST)).thenReturn(response());
        assertEquals("ollama", gateway.generate("PERSIAN", REQUEST).orElseThrow().provider());
    }
    @Test void unavailablePrimaryMayUseHealthyFallback() {
        var gateway = gateway(); route(); when(primary.available()).thenReturn(false);
        when(backup.available()).thenReturn(true); when(backup.generate(REQUEST)).thenReturn(response());
        assertTrue(gateway.generate("PERSIAN", REQUEST).orElseThrow().fallbackUsed());
        verify(primary, never()).generate(any());
    }
    @Test void explicitLegacyTimeoutMayFallback() {
        var gateway = gateway(); route(); when(primary.available()).thenReturn(true);
        when(primary.generate(REQUEST)).thenThrow(new IllegalStateException("OLLAMA_TIMEOUT"));
        when(backup.available()).thenReturn(true); when(backup.generate(REQUEST)).thenReturn(response());
        assertEquals("backup", gateway.generate("PERSIAN", REQUEST).orElseThrow().provider());
    }
    @Test void invalidJsonMustNotFallback() {
        var gateway = gateway(); route(); when(primary.available()).thenReturn(true);
        when(primary.generate(REQUEST)).thenThrow(new IllegalStateException("OLLAMA_INVALID_JSON"));
        assertThrows(IllegalStateException.class, () -> gateway.generate("PERSIAN", REQUEST));
        verify(backup, never()).available(); verify(backup, never()).generate(any());
    }
    @Test void securityExceptionMustNotFallback() {
        var gateway = gateway(); route(); when(primary.available()).thenReturn(true);
        when(primary.generate(REQUEST)).thenThrow(new SecurityException("synthetic denied"));
        assertThrows(SecurityException.class, () -> gateway.generate("PERSIAN", REQUEST));
        verify(backup, never()).available();
    }
    @Test void usageWriteFailureDoesNotRepeatSuccessfulGeneration() {
        var gateway = gateway(); route(); when(primary.available()).thenReturn(true);
        when(primary.generate(REQUEST)).thenReturn(response());
        // Match the exact varargs shape of the success insert.
        when(jdbc.update(anyString(), any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenThrow(new IllegalStateException("synthetic usage write failure"));
        assertThrows(IllegalStateException.class, () -> gateway.generate("PERSIAN", REQUEST));
        verify(primary, times(1)).generate(REQUEST); verify(backup, never()).available();
    }
    @Test void duplicateProviderIdsAreRejected() {
        when(primary.providerId()).thenReturn("OLLAMA"); when(backup.providerId()).thenReturn(" ollama ");
        assertThrows(IllegalStateException.class, () -> new AiModelRegistry(properties, List.of(primary, backup)));
    }
    @Test void disabledRegistryDoesNotResolveProviderForHealth() {
        when(primary.providerId()).thenReturn("ollama");
        var registry = new AiModelRegistry(properties, List.of(primary)); properties.setEnabled(false);
        assertTrue(registry.provider("ollama").isEmpty()); assertFalse(registry.status().enabled());
        verify(primary, never()).available();
    }
}
