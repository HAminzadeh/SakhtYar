package com.sakhtyar.agents.agent;
import com.sakhtyar.agents.core.*;
import com.sakhtyar.agents.glossary.PersianGlossaryService;
import com.sakhtyar.agents.provider.*;
import java.util.*;
import java.util.concurrent.CancellationException;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class PersianAgentFailureBoundaryTest {
    private final AiGateway gateway=mock(AiGateway.class);
    private final PersianGlossaryService glossary=mock(PersianGlossaryService.class);
    private final PersianAgent agent=new PersianAgent(glossary,gateway,mock(PersianAgentPromptService.class));
    private AgentResult run(RuntimeException failure){
        when(glossary.recognizedTerms(anyString())).thenReturn(Map.of());
        when(gateway.generate(anyString(),any())).thenThrow(failure);
        return agent.execute(new AgentRequest(UUID.randomUUID(),UUID.randomUUID(),null,"synthetic",Map.of()),mock(AgentExecutionContext.class));
    }
    @Test void securityDenialNotConvertedToSuccess(){assertThrows(SecurityException.class,()->run(new SecurityException("synthetic-secret")));}
    @Test void cancellationNotConvertedToSuccess(){assertThrows(CancellationException.class,()->run(new CancellationException("synthetic-secret")));}
    @Test void ordinaryFailureKeepsRulesWithoutRawMessage(){var r=run(new IllegalStateException("synthetic-secret"));assertEquals(AgentStatus.SUCCESS,r.status());assertFalse(r.warnings().toString().contains("synthetic-secret"));assertEquals("RULE_FALLBACK",r.data().get("parserMode"));}
}
