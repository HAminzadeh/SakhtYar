package com.sakhtyar.agents.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.sakhtyar.agents.core.AgentExecutionContext;
import com.sakhtyar.agents.core.AgentRequest;
import com.sakhtyar.agents.core.AgentResult;
import com.sakhtyar.agents.glossary.PersianGlossaryService;
import com.sakhtyar.agents.provider.PersianAgentAiService;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class PersianAgentFailureBoundaryTest {

    private final PersianGlossaryService glossary = mock(PersianGlossaryService.class);
    private final PersianAgentAiService aiService = mock(PersianAgentAiService.class);
    private final PersianAgent agent = new PersianAgent(glossary, aiService);

    @BeforeEach
    void setUp() {
        when(glossary.recognizedTerms(anyString())).thenReturn(Map.of());
    }

    @Test
    void securityDenialIsNotConvertedToRuleSuccess() {
        when(aiService.extract(anyString(), anyMap(), anyMap()))
                .thenThrow(new SecurityException("synthetic-secret"));

        assertThatThrownBy(this::run)
                .isInstanceOf(SecurityException.class)
                .hasMessage("synthetic-secret");
    }

    @Test
    void cancellationIsNotConvertedToRuleSuccess() {
        when(aiService.extract(anyString(), anyMap(), anyMap()))
                .thenThrow(new CancellationException("synthetic-cancel"));

        assertThatThrownBy(this::run)
                .isInstanceOf(CancellationException.class);
    }

    @Test
    void schemaFailureIsNotConvertedToRuleSuccess() {
        when(aiService.extract(anyString(), anyMap(), anyMap()))
                .thenThrow(new IllegalStateException("AI_STRUCTURED_OUTPUT_INVALID"));

        assertThatThrownBy(this::run)
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("AI_STRUCTURED_OUTPUT_INVALID");
    }

    @Test
    void unavailableProviderUsesOnlyDeterministicRuleFallback() {
        when(aiService.extract(anyString(), anyMap(), anyMap())).thenReturn(Optional.empty());

        AgentResult result = run();

        assertThat(result.status()).isEqualTo(com.sakhtyar.agents.core.AgentStatus.SUCCESS);
        assertThat(result.data()).containsEntry("parserMode", "RULE_FALLBACK");
        assertThat(result.warnings()).isNotEmpty();
        assertThat(result.warnings().toString()).doesNotContain("synthetic-secret");
    }

    private AgentResult run() {
        AgentRequest request = new AgentRequest(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                "ملک synthetic",
                Map.of()
        );
        return agent.execute(request, mock(AgentExecutionContext.class));
    }
}
