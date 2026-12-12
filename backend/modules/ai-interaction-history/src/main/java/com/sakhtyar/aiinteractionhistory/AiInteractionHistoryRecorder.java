package com.sakhtyar.aiinteractionhistory;

import com.sakhtyar.agentcontracts.AiInteractionRecorderPort;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/**
 * Append-only persistence adapter. Phase 3 candidate admits metadata-only copies;
 * token counts and costs remain authoritative in ai_usage_event.
 */
@Service
@ConditionalOnProperty(prefix = "sakhtyar.ai.interaction-history", name = "enabled", havingValue = "true", matchIfMissing = false)
public class AiInteractionHistoryRecorder implements AiInteractionRecorderPort {
    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;
    private volatile HistoryContentPolicy contentPolicy = HistoryContentPolicy.metadataOnly();

    public AiInteractionHistoryRecorder(JdbcTemplate jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    @org.springframework.beans.factory.annotation.Value("${sakhtyar.ai.interaction-history.message-policy:METADATA_ONLY}")
    private String messagePolicy = "METADATA_ONLY";
    @org.springframework.beans.factory.annotation.Value("${sakhtyar.ai.interaction-history.tool-policy:METADATA_ONLY}")
    private String toolPolicy = "METADATA_ONLY";
    @org.springframework.beans.factory.annotation.Value("${sakhtyar.ai.interaction-history.feedback-policy:METADATA_ONLY}")
    private String feedbackPolicy = "METADATA_ONLY";
    @org.springframework.beans.factory.annotation.Value("${sakhtyar.ai.interaction-history.redacted-retention-days:0}")
    private int retentionDays;

    @jakarta.annotation.PostConstruct
    void initializePolicy() {
        contentPolicy = new HistoryContentPolicy(HistoryContentPolicy.Mode.valueOf(messagePolicy),
                HistoryContentPolicy.Mode.valueOf(toolPolicy), HistoryContentPolicy.Mode.valueOf(feedbackPolicy), retentionDays);
        if (contentPolicy.mode(HistoryContentPolicy.Operation.MESSAGE) != HistoryContentPolicy.Mode.METADATA_ONLY
                || contentPolicy.mode(HistoryContentPolicy.Operation.TOOL) != HistoryContentPolicy.Mode.METADATA_ONLY
                || contentPolicy.mode(HistoryContentPolicy.Operation.FEEDBACK) != HistoryContentPolicy.Mode.METADATA_ONLY) {
            throw new IllegalStateException("HISTORY_CONTENT_ADMISSION_NOT_READY");
        }
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void beginTrace(TraceStarted event) {
        ensureTrace(event.traceId(), event.requestId(), event.conversationId(), event.caseId(), event.startedAt());
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordAgentExecution(AgentExecution event) {
        ensureTrace(event.traceId(), event.requestId(), event.conversationId(), event.caseId(), event.occurredAt());
        String eventKey = "agent:" + event.executionId();
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("executionId", event.executionId());
        metadata.put("requestId", event.requestId());
        metadata.put("conversationId", event.conversationId());
        metadata.put("caseId", event.caseId());
        insertEvent(event.traceId(), eventKey, "AGENT_EXECUTION", "AGENT", safeCode(event.agentCode()),
                safeOptionalCode(event.parentAgentCode()), event.requestId(), safeOutcome(event.outcome()),
                event.durationMs(), event.occurredAt(), null, null, metadata);
        if (event.parentAgentCode() != null && !event.parentAgentCode().isBlank()) {
            UUID id = stableId(event.traceId() + ":handoff:" + event.executionId());
            jdbc.update("""
                    insert into ai_interaction_agent_handoff
                    (handoff_id, trace_id, request_id, execution_id, parent_agent_code, child_agent_code, outcome, duration_ms, occurred_at)
                    values (?, ?, ?, ?, ?, ?, ?, ?, ?) on conflict (handoff_id) do nothing
                    """, id, event.traceId(), event.requestId(), event.executionId(), safeCode(event.parentAgentCode()),
                    safeCode(event.agentCode()), safeOutcome(event.outcome()), Math.max(0L, event.durationMs()), sqlTime(event.occurredAt()));
        }
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordModelAttempt(ModelAttempt event) {
        ensureTrace(event.traceId(), null, null, null, event.startedAt());
        jdbc.update("""
                insert into ai_interaction_model_attempt
                (attempt_id, trace_id, agent_code, provider_code, model_code, route_kind, fallback_used,
                 outcome, usage_event_id, prompt_fingerprint, error_code, started_at, completed_at, latency_ms, created_at)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, now())
                on conflict (attempt_id) do nothing
                """, event.attemptId(), event.traceId(), safeCode(event.agentCode()), safeCode(event.providerCode()),
                safeModel(event.modelCode()), safeCode(event.routeKind()), event.fallbackUsed(), safeOutcome(event.outcome()),
                event.usageEventId(), safeFingerprint(event.promptFingerprint()), safeOptionalCode(event.errorCode()),
                sqlTime(event.startedAt()), sqlTime(event.completedAt()), Math.max(0L, event.latencyMs()));
        String eventKey = "model:" + event.attemptId();
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("attemptId", event.attemptId());
        metadata.put("provider", safeCode(event.providerCode()));
        metadata.put("model", safeModel(event.modelCode()));
        metadata.put("routeKind", safeCode(event.routeKind()));
        metadata.put("fallbackUsed", event.fallbackUsed());
        metadata.put("usageEventId", event.usageEventId());
        insertEvent(event.traceId(), eventKey, "MODEL_ATTEMPT", "LLM", safeCode(event.providerCode()),
                null, event.attemptId(), safeOutcome(event.outcome()), event.latencyMs(), event.completedAt(),
                null, null, metadata);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordConversationMessage(ConversationMessage event) {
        ensureTrace(event.traceId(), null, event.conversationId(), event.caseId(), event.createdAt());
        String role = "ASSISTANT".equalsIgnoreCase(event.role()) ? "ASSISTANT" : "USER";
        String redacted = contentPolicy.text(HistoryContentPolicy.Operation.MESSAGE, event.content());
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("messageId", event.messageId());
        metadata.put("conversationId", event.conversationId());
        metadata.put("caseId", event.caseId());
        metadata.put("role", role);
        addPolicyMetadata(metadata, HistoryContentPolicy.Operation.MESSAGE, event.createdAt());
        insertEvent(event.traceId(), "message:" + event.messageId(), "CONVERSATION_MESSAGE", role,
                role + "_MESSAGE", null, event.messageId(), "RECORDED", null, event.createdAt(),
                redacted, redacted == null ? null : sha256(redacted), metadata);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordToolCall(ToolCall event) {
        ensureTrace(event.traceId(), null, event.conversationId(), event.caseId(), event.occurredAt());
        String args = json(contentPolicy.map(HistoryContentPolicy.Operation.TOOL, event.arguments()));
        String result = json(contentPolicy.map(HistoryContentPolicy.Operation.TOOL, event.result()));
        jdbc.update("""
                insert into ai_interaction_tool_call
                (tool_call_id, trace_id, conversation_id, case_id, agent_code, tool_code, outcome,
                 duration_ms, arguments_redacted, result_redacted, occurred_at, payload_policy, redaction_version, retention_until)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?::jsonb, ?, ?, ?, ?::timestamptz)
                on conflict (tool_call_id) do nothing
                """, event.toolCallId(), event.traceId(), event.conversationId(), event.caseId(),
                safeCode(event.agentCode()), safeCode(event.toolCode()), safeOutcome(event.outcome()),
                Math.max(0L, event.durationMs()), args, result, sqlTime(event.occurredAt()),
                contentPolicy.mode(HistoryContentPolicy.Operation.TOOL).name(), HistoryContentPolicy.VERSION,
                retentionText(HistoryContentPolicy.Operation.TOOL, event.occurredAt()));
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("toolCallId", event.toolCallId());
        metadata.put("toolCode", safeCode(event.toolCode()));
        addPolicyMetadata(metadata, HistoryContentPolicy.Operation.TOOL, event.occurredAt());
        insertEvent(event.traceId(), "tool:" + event.toolCallId(), "TOOL_CALL", "TOOL", safeCode(event.toolCode()),
                safeOptionalCode(event.agentCode()), event.toolCallId(), safeOutcome(event.outcome()), event.durationMs(),
                event.occurredAt(), null, null, metadata);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordFeedback(Feedback event) {
        ensureTrace(event.traceId(), null, event.conversationId(), event.caseId(), event.createdAt());
        String comment = contentPolicy.text(HistoryContentPolicy.Operation.FEEDBACK, event.comment());
        jdbc.update("""
                insert into ai_interaction_feedback
                (feedback_id, trace_id, conversation_id, case_id, rating, category_code, comment_redacted, created_at,
                 payload_policy, redaction_version, retention_until)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::timestamptz) on conflict (feedback_id) do nothing
                """, event.feedbackId(), event.traceId(), event.conversationId(), event.caseId(), event.rating(),
                safeOptionalCode(event.categoryCode()), comment, sqlTime(event.createdAt()),
                contentPolicy.mode(HistoryContentPolicy.Operation.FEEDBACK).name(), HistoryContentPolicy.VERSION,
                retentionText(HistoryContentPolicy.Operation.FEEDBACK, event.createdAt()));
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("feedbackId", event.feedbackId());
        metadata.put("rating", event.rating());
        metadata.put("category", safeOptionalCode(event.categoryCode()));
        addPolicyMetadata(metadata, HistoryContentPolicy.Operation.FEEDBACK, event.createdAt());
        insertEvent(event.traceId(), "feedback:" + event.feedbackId(), "USER_FEEDBACK", "USER", "FEEDBACK",
                null, event.feedbackId(), "RECORDED", null, event.createdAt(), comment, comment == null ? null : sha256(comment), metadata);
    }

    private static java.time.OffsetDateTime sqlTime(Instant instant) {
        return instant == null ? null : instant.atOffset(java.time.ZoneOffset.UTC);
    }

    private String retentionText(HistoryContentPolicy.Operation op, Instant at) {
        Instant until = contentPolicy.retentionUntil(op, at);
        return until == null ? null : until.toString();
    }

    private void addPolicyMetadata(Map<String, Object> metadata, HistoryContentPolicy.Operation op, Instant at) {
        metadata.put("payloadPolicy", contentPolicy.mode(op).name());
        metadata.put("redactionVersion", HistoryContentPolicy.VERSION);
        Instant until = contentPolicy.retentionUntil(op, at);
        if (until != null) metadata.put("retentionUntil", until.toString());
    }

    private void ensureTrace(UUID traceId, UUID requestId, UUID conversationId, UUID caseId, Instant at) {
        jdbc.update("""
                insert into ai_interaction_trace (trace_id, request_id, conversation_id, case_id, first_seen_at)
                values (?, ?, ?, ?, ?) on conflict (trace_id) do nothing
                """, traceId, requestId, conversationId, caseId, sqlTime(at == null ? Instant.now() : at));
    }

    private void insertEvent(UUID traceId, String eventKey, String eventType, String actorType, String actorCode,
                             String parentActorCode, UUID relatedEntityId, String outcome, Long durationMs,
                             Instant occurredAt, String content, String contentHash, Map<String, Object> metadata) {
        jdbc.update("""
                insert into ai_interaction_event
                (event_id, trace_id, event_key, event_type, actor_type, actor_code, parent_actor_code,
                 related_entity_id, outcome, duration_ms, occurred_at, content_redacted, content_sha256,
                 metadata_json, created_at, payload_policy, redaction_version, retention_until)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, now(), ?, ?, ?::timestamptz)
                on conflict (trace_id, event_key) do nothing
                """, stableId(traceId + ":" + eventKey), traceId, eventKey, eventType, actorType, actorCode,
                parentActorCode, relatedEntityId, outcome, durationMs == null ? null : Math.max(0L, durationMs),
                sqlTime(occurredAt == null ? Instant.now() : occurredAt), content, contentHash, json(metadata),
                metadata.getOrDefault("payloadPolicy", "METADATA_ONLY"), HistoryContentPolicy.VERSION, metadata.get("retentionUntil"));
    }

    private String json(Map<String, ?> value) {
        try {
            return objectMapper.writeValueAsString(value == null ? Map.of() : value);
        } catch (JacksonException ex) {
            return "{}";
        }
    }

    private static String safeCode(String value) {
        if (value == null) return "UNKNOWN";
        String code = value.trim().toUpperCase(java.util.Locale.ROOT);
        return code.matches("[A-Z0-9_-]{1,64}") ? code : "UNKNOWN";
    }

    private static String safeOptionalCode(String value) {
        return value == null || value.isBlank() ? null : safeCode(value);
    }

    private static String safeModel(String value) {
        if (value == null || value.isBlank()) return "UNKNOWN";
        String model = value.trim();
        return model.length() <= 128 && model.matches("[A-Za-z0-9._:/-]+") ? model : "UNKNOWN";
    }

    private static String safeOutcome(String value) {
        String outcome = safeCode(value);
        return switch (outcome) {
            case "SUCCESS", "FAILED", "REJECTED", "CANCELLED", "RECORDED", "PARTIAL", "UNKNOWN" -> outcome;
            default -> "UNKNOWN";
        };
    }

    private static String safeFingerprint(String value) {
        return value != null && value.matches("[0-9a-f]{64}") ? value : sha256("");
    }

    private static UUID stableId(String value) {
        return UUID.nameUUIDFromBytes(value.getBytes(StandardCharsets.UTF_8));
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is required by the Java platform", ex);
        }
    }
}
