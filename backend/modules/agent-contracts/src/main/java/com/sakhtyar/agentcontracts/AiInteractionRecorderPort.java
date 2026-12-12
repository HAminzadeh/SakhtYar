package com.sakhtyar.agentcontracts;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * Framework-free write contract for recording AI/agent interaction evidence.
 * Implementations must be best-effort: callers must never retry an AI operation
 * because history persistence failed.
 */
public interface AiInteractionRecorderPort {

    void beginTrace(TraceStarted event);

    void recordAgentExecution(AgentExecution event);

    void recordModelAttempt(ModelAttempt event);

    void recordConversationMessage(ConversationMessage event);

    void recordToolCall(ToolCall event);

    void recordFeedback(Feedback event);

    record TraceStarted(
            UUID traceId,
            UUID requestId,
            UUID conversationId,
            UUID caseId,
            Instant startedAt
    ) { }

    record AgentExecution(
            UUID traceId,
            UUID executionId,
            UUID requestId,
            UUID conversationId,
            UUID caseId,
            String agentCode,
            String parentAgentCode,
            String outcome,
            long durationMs,
            Instant occurredAt
    ) { }

    record ModelAttempt(
            UUID traceId,
            UUID attemptId,
            String agentCode,
            String providerCode,
            String modelCode,
            String routeKind,
            boolean fallbackUsed,
            String outcome,
            UUID usageEventId,
            String promptFingerprint,
            String errorCode,
            Instant startedAt,
            Instant completedAt,
            long latencyMs
    ) { }

    record ConversationMessage(
            UUID traceId,
            UUID messageId,
            UUID conversationId,
            UUID caseId,
            String role,
            String content,
            Instant createdAt
    ) { }

    record ToolCall(
            UUID traceId,
            UUID toolCallId,
            UUID conversationId,
            UUID caseId,
            String agentCode,
            String toolCode,
            String outcome,
            long durationMs,
            Map<String, ?> arguments,
            Map<String, ?> result,
            Instant occurredAt
    ) { }

    record Feedback(
            UUID traceId,
            UUID feedbackId,
            UUID conversationId,
            UUID caseId,
            int rating,
            String categoryCode,
            String comment,
            Instant createdAt
    ) { }
}
