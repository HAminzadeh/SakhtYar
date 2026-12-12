package com.sakhtyar.agents.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.sakhtyar.agents.core.AgentExecutionContext;
import com.sakhtyar.agents.core.AgentRequest;
import com.sakhtyar.agents.core.AgentResult;
import com.sakhtyar.agents.core.AgentStatus;
import com.sakhtyar.agents.glossary.PersianGlossaryService;
import com.sakhtyar.agents.provider.PersianAgentAiService;
import java.math.BigDecimal;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class PersianAgentExtractionTest {

    private final PersianGlossaryService glossary = mock(PersianGlossaryService.class);
    private final PersianAgentAiService aiService = mock(PersianAgentAiService.class);
    private final PersianAgent agent = new PersianAgent(glossary, aiService);

    @BeforeEach
    void setUp() {
        when(glossary.recognizedTerms(anyString())).thenReturn(Map.of());
        when(aiService.extract(anyString(), anyMap(), anyMap())).thenReturn(Optional.empty());
    }

    @Test
    void extractsPersianPropertyFactsWithDeterministicFallback() {
        AgentResult result = agent.execute(
                request("یه ملک ۵۰۰ متری تو پیروزی دارم که برای سال ۱۳۵۰ هست، دو طبقه و جنوبی هست"),
                mock(AgentExecutionContext.class)
        );

        assertThat(result.status()).isEqualTo(AgentStatus.SUCCESS);
        assertThat(result.data()).containsEntry("parserMode", "RULE_FALLBACK");
        @SuppressWarnings("unchecked")
        Map<String, Object> parameters = (Map<String, Object>) result.data().get("normalizedParameters");
        assertThat(parameters)
                .containsEntry("landAreaM2", new BigDecimal("500"))
                .containsEntry("location", "پیروزی")
                .containsEntry("constructionYear", new BigDecimal("1350"))
                .containsEntry("existingFloors", 2)
                .containsEntry("orientation", "SOUTH");
        assertThat(result.data()).containsKey("evidence");
        assertThat(result.data()).containsKey("assumptions");
    }

    @Test
    void doesNotTreatAllowedFloorsAsExistingFloors() {
        AgentResult result = agent.execute(
                request("ملک ۵ طبقه مجاز دارد"),
                mock(AgentExecutionContext.class)
        );

        assertThat(result.status()).isEqualTo(AgentStatus.SUCCESS);
        @SuppressWarnings("unchecked")
        Map<String, Object> parameters = (Map<String, Object>) result.data().get("normalizedParameters");
        assertThat(parameters).doesNotContainKey("existingFloors");
    }

    @Test
    void asksForIntentInsteadOfGuessingForUnclassifiedText() {
        AgentResult result = agent.execute(
                request("سلام، یک سوال دارم"),
                mock(AgentExecutionContext.class)
        );

        assertThat(result.status()).isEqualTo(AgentStatus.NEEDS_INPUT);
        assertThat(result.missingFields()).contains("intent");
        verifyNoInteractions(aiService);
    }

    private AgentRequest request(String message) {
        return new AgentRequest(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                message,
                Map.of()
        );
    }
}
