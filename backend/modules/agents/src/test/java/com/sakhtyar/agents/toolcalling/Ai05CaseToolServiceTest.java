package com.sakhtyar.agents.toolcalling;

import com.sakhtyar.agents.core.AgentType;
import com.sakhtyar.agents.provider.AiGateway;
import com.sakhtyar.agents.provider.AiModelProvider;
import com.sakhtyar.agents.security.AgentDataAdmission;
import com.sakhtyar.audit.application.AuditService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Spring authentication admission and local gateway selection with synthetic service doubles.
 */
class Ai05CaseToolServiceTest {
    static final UUID CASE = UUID.fromString("00000000-0000-4000-8000-000000000001");
    final AgentDataAdmission admission = mock(AgentDataAdmission.class);
    final DomainReadTools reader = mock(DomainReadTools.class);
    final AuditService audit = mock(AuditService.class);
    final AiGateway gateway = mock(AiGateway.class);

    private CaseToolService service(boolean enabled) {
        return new CaseToolService(admission, reader, audit, gateway, enabled);
    }

    private void auth(String... permissions) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("synthetic", "unused", AuthorityUtils.createAuthorityList(permissions)));
        when(admission.requireCase(CASE)).thenReturn("synthetic");
    }

    private void fakeResult() {
        when(reader.read(ToolSpec.CASE_SUMMARY, CASE)).thenReturn(Map.of("caseId", CASE, "status", "DRAFT", "updatedAt", Instant.parse("2026-01-01T00:00:00Z")));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void testerRejectedBeforeDomainOrGateway() {
        auth("AGENT_USE", "CASE_READ", "ROLE_TESTER");
        assertThrows(SecurityException.class, () -> service(true).selectAndRead(CASE, AgentType.RESEARCH, "خلاصه پرونده"));
        verifyNoInteractions(reader, gateway, audit);
    }

    @Test
    void caseReadAuthorityRequired() {
        auth("AGENT_USE");
        assertThrows(SecurityException.class, () -> service(false).catalog(CASE, AgentType.RESEARCH, null));
        verifyNoInteractions(reader, gateway, audit);
    }

    @Test
    void aclFailureStopsRead() {
        auth("AGENT_USE", "CASE_READ");
        when(admission.requireCase(CASE)).thenThrow(new SecurityException("private"));
        assertThrows(SecurityException.class, () -> service(false).read(CASE, AgentType.RESEARCH, "case-summary", "1.0", Map.of()));
        verifyNoInteractions(reader, gateway, audit);
    }

    @Test
    void selectionDisabledDoesNotCallGateway() {
        auth("AGENT_USE", "CASE_READ");
        var result = service(false).selectAndRead(CASE, AgentType.RESEARCH, "خلاصه پرونده");
        assertEquals(ToolExecutionPipeline.Status.MODEL_UNAVAILABLE, result.status());
        verifyNoInteractions(reader, gateway, audit);
    }

    @Test
    void syntheticPersianQuestionUsesExactAllowedTool() {
        auth("AGENT_USE", "CASE_READ");
        fakeResult();
        var response = new AiModelProvider.AiModelResponse("case-summary", Map.of(), "fake", 0, 0);
        when(gateway.generate(eq("TOOL_SELECTION"), any())).thenReturn(Optional.of(new AiGateway.GatewayExecution(response, "fake", false, 0L)));
        var result = service(true).selectAndRead(CASE, AgentType.RESEARCH, "خلاصه پرونده چیست؟");
        assertEquals(ToolExecutionPipeline.Status.SUCCESS, result.status());
        assertEquals(CASE, result.data().get("caseId"));
        verify(reader).read(ToolSpec.CASE_SUMMARY, CASE);
        verify(gateway, times(1)).generate(eq("TOOL_SELECTION"), argThat(r -> !r.systemPrompt().contains("property-facts") && r.structuredContext().isEmpty() && !r.systemPrompt().contains(CASE.toString())));
        verify(audit, times(2)).record(eq("AGENT_TOOL"), any(UUID.class), anyString(), anyMap());
    }

    @Test
    void modelCannotExpandPermission() {
        auth("AGENT_USE", "CASE_READ");
        var response = new AiModelProvider.AiModelResponse("property-facts", Map.of(), "fake", 0, 0);
        when(gateway.generate(eq("TOOL_SELECTION"), any())).thenReturn(Optional.of(new AiGateway.GatewayExecution(response, "fake", false, 0L)));
        var result = service(true).selectAndRead(CASE, AgentType.RESEARCH, "مشخصات ملک");
        assertEquals(ToolExecutionPipeline.Status.INVALID_SELECTION, result.status());
        verifyNoInteractions(reader, audit);
    }

    @Test
    void changedAuthenticationRejectsDomainResult() {
        auth("AGENT_USE", "CASE_READ");
        when(reader.read(ToolSpec.CASE_SUMMARY, CASE)).thenAnswer(x -> {
            auth("AGENT_USE", "CASE_READ");
            return Map.of("caseId", CASE, "status", "DRAFT", "updatedAt", Instant.now());
        });
        var result = service(false).read(CASE, AgentType.RESEARCH, "case-summary", "1.0", Map.of());
        assertEquals(ToolExecutionPipeline.Status.DENIED, result.status());
        assertTrue(result.data().isEmpty());
    }
}
