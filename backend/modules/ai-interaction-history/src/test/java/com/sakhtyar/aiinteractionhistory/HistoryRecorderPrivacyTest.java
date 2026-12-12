package com.sakhtyar.aiinteractionhistory;

import com.sakhtyar.agentcontracts.AiInteractionRecorderPort.*;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class HistoryRecorderPrivacyTest {
    @Test void defaultRecorderNeverPassesMessageContentOrHashToJdbc() {
        JdbcTemplate jdbc=mock(JdbcTemplate.class);
        var recorder=new AiInteractionHistoryRecorder(jdbc,new ObjectMapper());
        recorder.recordConversationMessage(new ConversationMessage(UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),"USER","SYNTHETIC_PRIVATE_TEXT",Instant.EPOCH));
        var args=ArgumentCaptor.forClass(Object[].class);
        verify(jdbc).update(contains("insert into ai_interaction_event"),args.capture());
        Object[] values=args.getValue();
        assertNull(values[11]); assertNull(values[12]);
        assertTrue(String.valueOf(values[13]).contains("METADATA_ONLY"));
        assertFalse(Arrays.toString(values).contains("SYNTHETIC_PRIVATE_TEXT"));
    }
    @Test void toolAndFeedbackDefaultToEmptyOrNullCopies() {
        JdbcTemplate jdbc=mock(JdbcTemplate.class);
        var recorder=new AiInteractionHistoryRecorder(jdbc,new ObjectMapper());
        UUID trace=UUID.randomUUID(), conversation=UUID.randomUUID(), caseId=UUID.randomUUID();
        recorder.recordToolCall(new ToolCall(trace,UUID.randomUUID(),conversation,caseId,"AGENT","TOOL","SUCCESS",1,Map.of("value","SYNTHETIC_PRIVATE"),Map.of("value","SYNTHETIC_PRIVATE"),Instant.EPOCH));
        var tool=ArgumentCaptor.forClass(Object[].class);
        verify(jdbc).update(contains("insert into ai_interaction_tool_call"),tool.capture());
        assertEquals("{}",tool.getValue()[8]); assertEquals("{}",tool.getValue()[9]);
        recorder.recordFeedback(new Feedback(trace,UUID.randomUUID(),conversation,caseId,3,"CATEGORY","SYNTHETIC_PRIVATE",Instant.EPOCH));
        var feedback=ArgumentCaptor.forClass(Object[].class);
        verify(jdbc).update(contains("insert into ai_interaction_feedback"),feedback.capture());
        assertNull(feedback.getValue()[6]);
    }
}
