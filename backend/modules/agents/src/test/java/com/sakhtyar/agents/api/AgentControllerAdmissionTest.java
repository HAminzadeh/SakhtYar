package com.sakhtyar.agents.api;
import com.sakhtyar.agents.conversation.AgentConversationService;
import com.sakhtyar.agents.core.AgentRegistry;
import com.sakhtyar.agents.input.PersianInputGateway;
import com.sakhtyar.agents.orchestrator.AgentOrchestrator;
import com.sakhtyar.agents.provider.AiModelRegistry;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class AgentControllerAdmissionTest {
    private final AgentOrchestrator orchestrator=mock(AgentOrchestrator.class);
    private final AgentRegistry registry=mock(AgentRegistry.class);
    private final AiModelRegistry models=mock(AiModelRegistry.class);
    private final AgentConversationService conversations=mock(AgentConversationService.class);
    private final PersianInputGateway input=mock(PersianInputGateway.class);
    private final AgentController controller=new AgentController(orchestrator,registry,models,conversations,input);
    @Test void invalidLegacyInputRejectedBeforeConversationPersistence(){var r=new AgentDtos.AgentChatRequest(null,null,"x".repeat(262145),Map.of());var ex=assertThrows(ResponseStatusException.class,()->controller.chat(r));assertEquals(HttpStatus.BAD_REQUEST,ex.getStatusCode());verifyNoInteractions(orchestrator,registry,models,conversations,input);}
    @Test void deniedConversationDoesNotPersistMessageOrInvokeInput(){var id=UUID.randomUUID();var caseId=UUID.randomUUID();when(conversations.ensureConversation(id,caseId)).thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND,"synthetic"));assertThrows(ResponseStatusException.class,()->controller.chat(new AgentDtos.AgentChatRequest(id,caseId,"synthetic",Map.of())));verify(conversations).ensureConversation(id,caseId);verifyNoMoreInteractions(conversations);verifyNoInteractions(orchestrator,registry,models,input);}
}
