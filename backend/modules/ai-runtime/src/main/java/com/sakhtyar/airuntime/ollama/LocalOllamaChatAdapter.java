package com.sakhtyar.airuntime.ollama;

import com.sakhtyar.airuntime.api.*;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.request.ResponseFormat;
import dev.langchain4j.model.chat.request.ResponseFormatType;
import dev.langchain4j.model.chat.request.json.JsonSchema;
import dev.langchain4j.model.chat.request.json.JsonRawSchema;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.ollama.OllamaChatModel;
import dev.langchain4j.model.ollama.OllamaChatRequestParameters;
import dev.langchain4j.exception.AuthenticationException;
import dev.langchain4j.exception.RateLimitException;
import dev.langchain4j.exception.TimeoutException;
import java.util.List;
import java.util.Objects;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.JsonNode;

/** Isolated local transport; not registered in Spring or used by any product module yet.
 * Production admission, daemon no-cloud attestation and lifecycle are separate gates.
 */
public final class LocalOllamaChatAdapter implements ChatPort {
    private static final List<String> INTENTS = List.of("PROPERTY_ANALYSIS", "PARTNERSHIP_ANALYSIS",
            "PROPERTY_VALUATION", "BUILDABILITY_ANALYSIS", "CONTRACT_REVIEW", "BUILDER_MATCHING", "RESEARCH");
    private final ChatModel model;
    private final LocalOllamaSettings settings;
    private final ChatAdmission admission;
    private final ObjectMapper mapper = new ObjectMapper();

    public LocalOllamaChatAdapter(LocalOllamaSettings settings, ChatAdmission admission) {
        this.settings = Objects.requireNonNull(settings);
        this.admission = Objects.requireNonNull(admission);
        model = OllamaChatModel.builder().baseUrl(settings.baseUrl()).modelName(settings.model())
                .httpClientBuilder(new com.sakhtyar.airuntime.transport.PinnedChatHttpBuilder(
                        java.net.URI.create(settings.baseUrl() + "/api/chat"), settings.timeout(), this::requireAllowed))
                .timeout(settings.timeout()).maxRetries(0).returnThinking(false)
                .logRequests(false).logResponses(false).build();
    }

    @Override public ChatResult chat(ChatInput input) {
        requireAllowed();
        if (input == null) throw new ChatFailure(ChatFailure.Code.INVALID_REQUEST);
        var params = OllamaChatRequestParameters.builder().modelName(settings.model())
                .temperature(settings.temperature()).numCtx(settings.contextLength())
                .maxOutputTokens(settings.maxOutputTokens()).numBatch(settings.numBatch())
                .numThread(settings.numThreads()).useMmap(settings.useMmap())
                .keepAlive(settings.keepAliveSeconds()).think(settings.think()).truncate(false);
        switch (input.outputMode()) {
            case TEXT -> params.responseFormat(ResponseFormat.TEXT);
            case JSON_OBJECT -> params.responseFormat(ResponseFormat.JSON);
            case PERSIAN_INTENT -> params.responseFormat(intentSchema());
        }
        var request = ChatRequest.builder().parameters(params.build())
                .messages(input.systemMessage().isBlank()
                        ? List.of(UserMessage.from(input.userMessage()))
                        : List.of(SystemMessage.from(input.systemMessage()), UserMessage.from(input.userMessage())))
                .build();
        requireAllowed();
        ChatResponse response;
        try {
            response = model.chat(request);
        } catch (ChatFailure ex) {
            throw ex;
        } catch (TimeoutException ex) {
            throw new ChatFailure(ChatFailure.Code.TIMEOUT);
        } catch (RateLimitException ex) {
            throw new ChatFailure(ChatFailure.Code.RATE_LIMIT);
        } catch (AuthenticationException ex) {
            throw new ChatFailure(ChatFailure.Code.AUTHENTICATION);
        } catch (RuntimeException ex) {
            if (Thread.currentThread().isInterrupted()) throw new ChatFailure(ChatFailure.Code.CANCELLED);
            throw new ChatFailure(ChatFailure.Code.TRANSPORT_OR_PROVIDER);
        }
        requireAllowed();
        if (response == null || response.aiMessage() == null || response.aiMessage().hasToolExecutionRequests()) {
            throw new ChatFailure(ChatFailure.Code.INVALID_RESPONSE);
        }
        if (response.finishReason() != null && "LENGTH".equals(response.finishReason().name())) {
            throw new ChatFailure(ChatFailure.Code.OUTPUT_LIMIT);
        }
        String text = response.aiMessage().text();
        if (text == null || text.isBlank()) throw new ChatFailure(ChatFailure.Code.INVALID_RESPONSE);
        ModelPayloadGuard.text(text);
        if (input.outputMode() != ChatInput.OutputMode.TEXT) validateJson(text, input.outputMode());
        var usage = response.tokenUsage();
        return new ChatResult(text, response.modelName(), usage == null ? null : usage.inputTokenCount(),
                usage == null ? null : usage.outputTokenCount());
    }

    private void requireAllowed() {
        RuntimeSafety.requireRunning();
        if (Thread.currentThread().isInterrupted()) throw new ChatFailure(ChatFailure.Code.CANCELLED);
        try { admission.requireAllowed(); }
        catch (RuntimeException ex) { throw new ChatFailure(ChatFailure.Code.POLICY_DENIED); }
    }

    private static ResponseFormat intentSchema() {
        // LangChain4j 1.24.1 converts Ollama's typed schema in non-strict mode,
        // omitting additionalProperties. Raw schema preserves the exact contract.
        // The enum is generated solely from the fixed, trusted INTENTS constants.
        String schema = """
                {
                  "type": "object",
                  "properties": {
                    "intent": {"type": "string", "enum": ["%s"]},
                    "normalizedText": {"type": "string"},
                    "parameters": {"type": "object", "additionalProperties": true}
                  },
                  "required": ["intent", "parameters"],
                  "additionalProperties": false
                }
                """.formatted(String.join("\", \"", INTENTS));
        return ResponseFormat.builder().type(ResponseFormatType.JSON)
                .jsonSchema(JsonSchema.builder().name("persian_intent")
                        .rootElement(JsonRawSchema.from(schema)).build()).build();
    }

    private void validateJson(String text, ChatInput.OutputMode mode) {
        try {
            // Read the complete document, rejecting a second JSON value/trailing garbage.
            ModelPayloadGuard.jsonText(text);
            var reader = mapper.readerFor(JsonNode.class)
                    .with(tools.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .with(tools.jackson.databind.DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY);
            JsonNode root = reader.readValue(text);
            if (root == null || !root.isObject()) throw new ChatFailure(ChatFailure.Code.INVALID_RESPONSE);
            ModelPayloadGuard.result(text,mapper.readValue(text,java.util.Map.class));
            if (mode == ChatInput.OutputMode.PERSIAN_INTENT) {
                if (!root.path("intent").isTextual() || !INTENTS.contains(root.path("intent").asText())
                        || !root.path("parameters").isObject()
                        || (root.has("normalizedText") && !root.path("normalizedText").isTextual())
                        || root.size() != (root.has("normalizedText") ? 3 : 2)) {
                    throw new ChatFailure(ChatFailure.Code.INVALID_RESPONSE);
                }
            }
        } catch (ChatFailure ex) { throw ex; }
        catch (RuntimeException ex) { throw new ChatFailure(ChatFailure.Code.INVALID_RESPONSE); }
    }
}
