package com.sakhtyar.agents.conversation;

import com.sakhtyar.agents.security.AgentDataAdmission;
import com.sakhtyar.agents.core.AgentContracts;
import com.sakhtyar.agents.core.AgentRequest;
import com.sakhtyar.agents.orchestrator.AgentWorkflowResult;
import com.sakhtyar.agents.persistence.AgentConversationEntity;
import com.sakhtyar.agents.persistence.AgentConversationRepository;
import com.sakhtyar.agents.persistence.AgentMessageEntity;
import com.sakhtyar.agents.persistence.AgentMessageRepository;
import com.sakhtyar.agents.persistence.AgentRunEntity;
import com.sakhtyar.agents.persistence.AgentRunRepository;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

@Service
public class AgentConversationService {

    private final AgentConversationRepository conversationRepository;
    private final AgentMessageRepository messageRepository;
    private final AgentRunRepository runRepository;
    private final ObjectMapper objectMapper;
    private final AgentDataAdmission admission;

    public AgentConversationService(
            AgentConversationRepository conversationRepository,
            AgentMessageRepository messageRepository,
            AgentRunRepository runRepository,
            ObjectMapper objectMapper,
            AgentDataAdmission admission
    ) {
        this.conversationRepository = conversationRepository;
        this.messageRepository = messageRepository;
        this.runRepository = runRepository;
        this.objectMapper = objectMapper;
        this.admission = admission;
    }

    @Transactional
    public UUID ensureConversation(UUID conversationId, UUID caseId) {
        String actor = admission.requireCase(caseId);
        if (conversationId != null) {
            AgentConversationEntity entity = ownedConversation(conversationId);
            if (!Objects.equals(caseId, entity.getCaseId())) throw AgentDataAdmission.notFound();
            entity.touch(caseId);
            conversationRepository.save(entity);
            return conversationId;
        }
        UUID id = UUID.randomUUID();
        Instant now = Instant.now();
        conversationRepository.save(new AgentConversationEntity(id,caseId,actor,now,now));
        return id;
    }

    @Transactional
    public void addUserMessage(UUID conversationId, String content) {
        ownedConversation(conversationId);
        messageRepository.save(new AgentMessageEntity(
                UUID.randomUUID(),
                conversationId,
                "USER",
                content == null ? "" : content,
                null,
                Instant.now()
        ));
    }

    @Transactional
    public void addAssistantMessage(
            UUID conversationId,
            AgentWorkflowResult result
    ) {
        requireConversation(conversationId,result.caseId());
        if (!Objects.equals(conversationId,result.conversationId())) throw AgentDataAdmission.notFound();
        messageRepository.save(new AgentMessageEntity(
                UUID.randomUUID(),
                conversationId,
                "ASSISTANT",
                result.message(),
                toJson(result),
                Instant.now()
        ));
    }

    @Transactional
    public void recordRun(
            AgentRequest request,
            AgentWorkflowResult result,
            long durationMs
    ) {
        requireConversation(request.conversationId(),request.caseId());
        if (!Objects.equals(request.conversationId(),result.conversationId())
                || !Objects.equals(request.caseId(),result.caseId())
                || !Objects.equals(request.requestId(),result.requestId())) throw AgentDataAdmission.notFound();
        runRepository.save(new AgentRunEntity(
                UUID.randomUUID(),
                request.requestId(),
                result.conversationId(),
                request.caseId(),
                AgentContracts.SCHEMA_VERSION,
                result.intent() == null ? null : result.intent().name(),
                result.workflow() == null ? null : result.workflow().name(),
                result.status().name(),
                Math.max(0L, durationMs),
                toJson(Map.of(
                        "message", request.message(),
                        "parameters", request.parameters()
                )),
                toJson(result),
                Instant.now()
        ));
    }

    @Transactional(readOnly = true)
    public List<AgentMessageView> messages(UUID conversationId) {
        ownedConversation(conversationId);
        return messageRepository
                .findAllByConversationIdOrderByCreatedAtAsc(conversationId)
                .stream()
                .map(entity -> new AgentMessageView(
                        entity.getId(),
                        entity.getConversationId(),
                        entity.getRole(),
                        entity.getContent(),
                        entity.getPayloadText(),
                        entity.getCreatedAt()
                ))
                .toList();
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JacksonException ex) {
            return "{\"serializationError\":true}";
        }
    }

    @Transactional(readOnly = true)
    public void requireConversation(UUID conversationId, UUID caseId) {
        var entity=ownedConversation(conversationId);
        if (!Objects.equals(caseId,entity.getCaseId())) throw AgentDataAdmission.notFound();
    }

    private AgentConversationEntity ownedConversation(UUID id) {
        admission.requireActor();
        if (id==null) throw AgentDataAdmission.notFound();
        var entity=conversationRepository.findById(id).orElseThrow(AgentDataAdmission::notFound);
        admission.requireOwned(entity.getCreatedBy(),entity.getCaseId());
        return entity;
    }

    public record AgentMessageView(
            UUID id,
            UUID conversationId,
            String role,
            String content,
            String payloadText,
            Instant createdAt
    ) {
    }
}
