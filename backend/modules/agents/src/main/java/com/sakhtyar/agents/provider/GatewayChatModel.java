package com.sakhtyar.agents.provider;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.request.ChatRequestParameters;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.output.TokenUsage;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Policy-aware LangChain4j adapter. All model calls are delegated to AiGateway.
 * It deliberately supports only one system message and one plain-text user
 * message; tools, model overrides, multimodal content and streaming are denied.
 */
public final class GatewayChatModel implements ChatModel {

    private static final int MAX_SYSTEM_CHARS = 65_536;
    private static final int MAX_USER_CHARS = 48_000;

    private final AiGateway gateway;
    private final String agentCode;
    private final Map<String, Object> structuredContext;
    private final ThreadLocal<AiGateway.GatewayExecution> lastExecution = new ThreadLocal<>();

    public GatewayChatModel(
            AiGateway gateway,
            String agentCode,
            Map<String, Object> structuredContext
    ) {
        if (gateway == null || agentCode == null || !agentCode.matches("[A-Z0-9_]{2,64}")) {
            throw new IllegalArgumentException("AI_GATEWAY_CHAT_MODEL_CONFIGURATION_INVALID");
        }
        this.gateway = gateway;
        this.agentCode = agentCode;
        this.structuredContext = structuredContext == null
                ? Map.of()
                : Map.copyOf(structuredContext);
    }

    @Override
    public ChatResponse doChat(ChatRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("AI_CHAT_REQUEST_REQUIRED");
        }
        rejectOverrides(request.parameters());

        String system = null;
        String user = null;
        List<ChatMessage> messages = request.messages();
        if (messages == null || messages.size() != 2) {
            throw new IllegalStateException("AI_CHAT_MESSAGE_SHAPE_NOT_ALLOWED");
        }

        for (ChatMessage message : messages) {
            if (message instanceof SystemMessage systemMessage) {
                if (system != null) {
                    throw new IllegalStateException("AI_CHAT_MESSAGE_SHAPE_NOT_ALLOWED");
                }
                system = systemMessage.text();
            } else if (message instanceof UserMessage userMessage) {
                if (user != null || !userMessage.hasSingleText()) {
                    throw new IllegalStateException("AI_CHAT_MESSAGE_SHAPE_NOT_ALLOWED");
                }
                user = userMessage.singleText();
            } else {
                throw new IllegalStateException("AI_CHAT_MESSAGE_TYPE_NOT_ALLOWED");
            }
        }

        if (system == null || system.isBlank() || user == null || user.isBlank()) {
            throw new IllegalStateException("AI_CHAT_MESSAGE_REQUIRED");
        }
        if (system.length() > MAX_SYSTEM_CHARS || user.length() > MAX_USER_CHARS) {
            throw new IllegalStateException("AI_INPUT_LIMIT");
        }
        if (lastExecution.get() != null) {
            throw new IllegalStateException("AI_GATEWAY_EXECUTION_CONTEXT_NOT_CLEARED");
        }

        Optional<AiGateway.GatewayExecution> result = gateway.generate(
                agentCode,
                new AiModelProvider.AiModelRequest(system, user, structuredContext)
        );
        if (result.isEmpty()) {
            throw new IllegalStateException("AI_PROVIDER_UNAVAILABLE");
        }

        AiGateway.GatewayExecution execution = result.get();
        lastExecution.set(execution);
        AiModelProvider.AiModelResponse response = execution.response();
        return ChatResponse.builder()
                .aiMessage(AiMessage.from(response.text()))
                .modelName(response.model())
                .tokenUsage(new TokenUsage(
                        tokenCount(response.inputTokens()),
                        tokenCount(response.outputTokens())
                ))
                .build();
    }

    AiGateway.GatewayExecution consumeExecution() {
        AiGateway.GatewayExecution execution = lastExecution.get();
        lastExecution.remove();
        return execution;
    }

    void clearExecution() {
        lastExecution.remove();
    }

    private static void rejectOverrides(ChatRequestParameters parameters) {
        if (parameters == null) {
            return;
        }
        boolean hasTools = parameters.toolSpecifications() != null
                && !parameters.toolSpecifications().isEmpty();
        boolean hasStops = parameters.stopSequences() != null
                && !parameters.stopSequences().isEmpty();
        if (parameters.modelName() != null
                || parameters.temperature() != null
                || parameters.topP() != null
                || parameters.topK() != null
                || parameters.frequencyPenalty() != null
                || parameters.presencePenalty() != null
                || parameters.maxOutputTokens() != null
                || hasStops
                || hasTools
                || parameters.toolChoice() != null
                || parameters.responseFormat() != null) {
            throw new IllegalStateException("AI_MODEL_POLICY_OVERRIDE_NOT_ALLOWED");
        }
    }

    private static Integer tokenCount(long value) {
        if (value <= 0) {
            return null;
        }
        return Math.toIntExact(value);
    }
}
