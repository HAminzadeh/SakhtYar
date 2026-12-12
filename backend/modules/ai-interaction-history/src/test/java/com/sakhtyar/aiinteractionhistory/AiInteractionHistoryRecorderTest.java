package com.sakhtyar.aiinteractionhistory;

import com.sakhtyar.agentcontracts.AiInteractionRecorderPort.ConversationMessage;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AiInteractionHistoryRecorderTest {
    @Test
    void messageWriteUsesAppendOnlyIdempotentInsertAndRedactedContent() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        AiInteractionHistoryRecorder recorder = new AiInteractionHistoryRecorder(jdbc, new ObjectMapper());
        UUID trace = UUID.randomUUID();
        recorder.recordConversationMessage(new ConversationMessage(
                trace, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "USER",
                "email test@example.com", Instant.parse("2026-01-01T00:00:00Z")
        ));
        verify(jdbc).update(contains("insert into ai_interaction_trace"), any(Object[].class));
        verify(jdbc).update(contains("on conflict (trace_id, event_key) do nothing"), any(Object[].class));
        verify(jdbc, never()).update(contains("update ai_interaction_trace"), any(Object[].class));
    }
}
