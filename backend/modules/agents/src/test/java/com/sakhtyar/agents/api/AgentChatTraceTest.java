package com.sakhtyar.agents.api;

import com.sakhtyar.agents.conversation.AgentConversationService;
import com.sakhtyar.agents.core.*;
import com.sakhtyar.agents.input.*;
import com.sakhtyar.agents.orchestrator.AgentOrchestrator;
import com.sakhtyar.agents.orchestrator.AgentWorkflowResult;
import com.sakhtyar.agents.provider.AiModelRegistry;
import com.sakhtyar.agents.security.AgentDataAdmission;
import com.sakhtyar.audit.application.AuditService;
import java.util.*;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

/** Actual input gateway and controller with synthetic dependencies; no Spring context, DB or network. */
class AgentChatTraceTest {
    private final UUID caseId=UUID.randomUUID(),conversationId=UUID.randomUUID();
    private final AgentConversationService conversations=mock(AgentConversationService.class);
    private final AgentDataAdmission admission=mock(AgentDataAdmission.class);
    private final PersianInputCanonicalizer canonicalizer=mock(PersianInputCanonicalizer.class);
    private final InputGatewayKnowledgeResolver resolver=mock(InputGatewayKnowledgeResolver.class);
    private final PersianInputRequestRepository repository=mock(PersianInputRequestRepository.class);
    private final AuditService audit=mock(AuditService.class);
    private final AgentOrchestrator orchestrator=mock(AgentOrchestrator.class);
    private final List<Map<String,Object>> inputEvents=new ArrayList<>();
    private final PersianInputGateway input=new PersianInputGateway(canonicalizer,resolver,repository,audit,admission,conversations);
    private final AgentController controller=new AgentController(orchestrator,mock(AgentRegistry.class),mock(AiModelRegistry.class),conversations,input);
    @BeforeEach void setup(){
        when(conversations.ensureConversation(null,caseId)).thenReturn(conversationId);
        when(admission.requireCase(caseId)).thenReturn("synthetic");
        when(canonicalizer.canonicalize(anyString(),anyMap())).thenReturn(new PersianInputCanonicalizer.Canonicalization(Map.of(),List.of()));
        when(resolver.resolve(anyString(),eq(caseId))).thenReturn(new InputGatewayKnowledgeResolver.Resolution(Map.of(),List.of()));
        doAnswer(i->{inputEvents.add(i.getArgument(3));return null;}).when(audit).record(eq("PERSIAN_INPUT_REQUEST"),any(UUID.class),eq("PERSIAN_INPUT_NORMALIZED"),anyMap());
    }
    private AgentDtos.AgentChatRequest chat(){return new AgentDtos.AgentChatRequest(null,caseId,"synthetic",Map.of());}
    private AgentWorkflowResult result(AgentRequest r){return new AgentWorkflowResult("1.0",r.requestId(),r.conversationId(),r.caseId(),AgentIntent.PROPERTY_ANALYSIS,AgentWorkflowType.PROPERTY_ANALYSIS,AgentStatus.SUCCESS,"synthetic",Map.of(),List.of(),Map.of(),List.of());}
    @Test void inputAuditAndOrchestrationShareRootAndNextChatGetsNewId(){
        when(orchestrator.execute(any(AgentRequest.class))).thenAnswer(i->{assertEquals(inputEvents.getLast().get("agentCorrelationId"),AgentTraceContext.correlationOrNew());return result(i.getArgument(0));});
        controller.chat(chat());controller.chat(chat());assertEquals(2,inputEvents.size());assertNotEquals(inputEvents.get(0).get("agentCorrelationId"),inputEvents.get(1).get("agentCorrelationId"));
        assertFalse(inputEvents.get(0).containsKey("caseId"));assertFalse(inputEvents.get(0).containsKey("conversationId"));assertFalse(inputEvents.get(0).containsKey("rawText"));
        verify(conversations,times(2)).recordRun(any(AgentRequest.class),any(AgentWorkflowResult.class),anyLong());
    }
    @Test void chatFailureRestoresEnclosingContextAndDoesNotSaveResult(){
        when(orchestrator.execute(any(AgentRequest.class))).thenThrow(new SecurityException("synthetic"));
        try(var enclosing=AgentTraceContext.openRequest()){
            UUID prior=AgentTraceContext.correlationOrNew();assertThrows(SecurityException.class,()->controller.chat(chat()));assertEquals(prior,AgentTraceContext.correlationOrNew());assertNotEquals(prior,inputEvents.getFirst().get("agentCorrelationId"));
        }
        verify(conversations,never()).addAssistantMessage(any(UUID.class),any(AgentWorkflowResult.class));verify(conversations,never()).recordRun(any(),any(),anyLong());
    }
    @Test void directInputCallUsesGeneratedDiagnosticId(){
        input.process(caseId,conversationId,"synthetic",Map.of());input.process(caseId,conversationId,"synthetic",Map.of());assertInstanceOf(UUID.class,inputEvents.getFirst().get("agentCorrelationId"));assertNotEquals(inputEvents.get(0).get("agentCorrelationId"),inputEvents.get(1).get("agentCorrelationId"));
    }
}
