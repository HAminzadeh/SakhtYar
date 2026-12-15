package com.sakhtyar.airuntime.external;

import com.sakhtyar.airuntime.api.*;
import com.sakhtyar.airuntime.transport.PinnedChatHttpBuilder;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.exception.AuthenticationException;
import dev.langchain4j.exception.RateLimitException;
import dev.langchain4j.exception.TimeoutException;
import dev.langchain4j.http.client.HttpClientBuilder;
import dev.langchain4j.model.anthropic.AnthropicChatModel;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.openai.OpenAiChatModel;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import tools.jackson.databind.*;

/** Explicitly constructed, non-registered adapter. External calls require actual trusted egress approval.
 * Anthropic uses its native Messages integration. Other providers use the supported Chat Completions dialect.
 * JSON modes use explicit output instructions and strict local validation, not a claim of native schema support.
 */
public final class ExternalChatAdapter implements ChatPort {
    private static final List<String> INTENTS=List.of("PROPERTY_ANALYSIS","PARTNERSHIP_ANALYSIS","PROPERTY_VALUATION",
            "BUILDABILITY_ANALYSIS","CONTRACT_REVIEW","BUILDER_MATCHING","RESEARCH");
    private final ExternalModelSettings settings;
    private final ExternalEgressAdmission approval;
    private final boolean productionTransport;
    private final Function<String,String> secretLookup;
    private final Function<Runnable,HttpClientBuilder> transport;
    private final ObjectMapper mapper=new ObjectMapper();
    public ExternalChatAdapter(ExternalModelSettings settings, ExternalEgressAdmission approval) {
        this(settings,approval,System::getenv,check->new PinnedChatHttpBuilder(settings.chatUri(),settings.timeout(),check),true);
    }
    // Package-private synthetic transport seam; never wired from Spring, HTTP, or model output.
    ExternalChatAdapter(ExternalModelSettings settings,ExternalEgressAdmission approval,Function<String,String> secretLookup,
            Function<Runnable,HttpClientBuilder> transport) {
        this(settings,approval,secretLookup,transport,false);
    }
    private ExternalChatAdapter(ExternalModelSettings settings,ExternalEgressAdmission approval,Function<String,String> secretLookup,
            Function<Runnable,HttpClientBuilder> transport,boolean productionTransport) {
        this.productionTransport=productionTransport;
        this.settings=Objects.requireNonNull(settings); this.approval=Objects.requireNonNull(approval);
        this.secretLookup=Objects.requireNonNull(secretLookup); this.transport=Objects.requireNonNull(transport);
    }
    @Override public ChatResult chat(ChatInput input) {
        if (input==null) throw new ChatFailure(ChatFailure.Code.INVALID_REQUEST);
        check(input);
        String key;
        try { key=secretLookup.apply(settings.provider().secretEnv()); }
        catch (RuntimeException ex) { throw new ChatFailure(ChatFailure.Code.AUTHENTICATION); }
        if (key==null || key.isBlank() || key.length()>4096 || key.codePoints().anyMatch(Character::isISOControl))
            throw new ChatFailure(ChatFailure.Code.AUTHENTICATION);
        String system=input.systemMessage();
        if (input.outputMode()==ChatInput.OutputMode.JSON_OBJECT) system+="\nReturn exactly one JSON object, no fences or commentary.";
        if (input.outputMode()==ChatInput.OutputMode.PERSIAN_INTENT) system+="\nReturn exactly one JSON object: required intent (one of "
                +String.join(", ",INTENTS)+"), required parameters (object), optional normalizedText (string), no other root fields.";
        ChatResponse response;
        try {
            ChatModel model=createModel(key,transport.apply(()->check(input)));
            var request=ChatRequest.builder().messages(system.isBlank()?List.of(UserMessage.from(input.userMessage())):
                    List.of(SystemMessage.from(system),UserMessage.from(input.userMessage()))).build();
            check(input);
            response=model.chat(request);
        } catch (ChatFailure ex) { throw ex; }
        catch (TimeoutException ex) { throw new ChatFailure(ChatFailure.Code.TIMEOUT); }
        catch (RateLimitException ex) { throw new ChatFailure(ChatFailure.Code.RATE_LIMIT); }
        catch (AuthenticationException ex) { throw new ChatFailure(ChatFailure.Code.AUTHENTICATION); }
        catch (RuntimeException ex) {
            if (Thread.currentThread().isInterrupted()) throw new ChatFailure(ChatFailure.Code.CANCELLED);
            throw new ChatFailure(ChatFailure.Code.TRANSPORT_OR_PROVIDER);
        }
        check(input);
        if (response==null || response.aiMessage()==null || response.aiMessage().hasToolExecutionRequests())
            throw new ChatFailure(ChatFailure.Code.INVALID_RESPONSE);
        if (response.finishReason()!=null && "LENGTH".equals(response.finishReason().name()))
            throw new ChatFailure(ChatFailure.Code.OUTPUT_LIMIT);
        String text=response.aiMessage().text();
        if (text==null || text.isBlank()) throw new ChatFailure(ChatFailure.Code.INVALID_RESPONSE);
        ModelPayloadGuard.text(text);
        validate(text,input.outputMode());
        var usage=response.tokenUsage();
        return new ChatResult(text,response.modelName()==null?settings.model():response.modelName(),
                usage==null?null:usage.inputTokenCount(),usage==null?null:usage.outputTokenCount());
    }
    private void check(ChatInput input) {
        if (Thread.currentThread().isInterrupted()) throw new ChatFailure(ChatFailure.Code.CANCELLED);
        RuntimeSafety.requireRunning();
        if (productionTransport || !settings.enabled()) throw new ChatFailure(ChatFailure.Code.POLICY_DENIED);
        try { approval.requireAllowed(settings,input); }
        catch (RuntimeException ex) { throw new ChatFailure(ChatFailure.Code.POLICY_DENIED); }
    }
    private ChatModel createModel(String key,HttpClientBuilder client) {
        if (settings.provider()==ExternalModelSettings.Provider.ANTHROPIC)
            return AnthropicChatModel.builder().baseUrl(settings.baseUri().toString()).apiKey(key).modelName(settings.model())
                    .maxTokens(settings.maxOutputTokens()).timeout(settings.timeout()).maxRetries(0)
                    .logRequests(false).logResponses(false).httpClientBuilder(client).build();
        var b=OpenAiChatModel.builder().baseUrl(settings.baseUri().toString()).apiKey(key).modelName(settings.model())
                .timeout(settings.timeout()).maxRetries(0).logRequests(false).logResponses(false).httpClientBuilder(client);
        if (settings.provider()==ExternalModelSettings.Provider.OPENAI || settings.provider()==ExternalModelSettings.Provider.AZURE_OPENAI) {
            b.maxCompletionTokens(settings.maxOutputTokens());
            if (settings.provider()==ExternalModelSettings.Provider.OPENAI) b.store(false);
        } else b.maxTokens(settings.maxOutputTokens());
        return b.build();
    }
    private void validate(String text,ChatInput.OutputMode mode) {
        if (mode==ChatInput.OutputMode.TEXT) return;
        try {
            ModelPayloadGuard.jsonText(text);
            JsonNode root=mapper.readerFor(JsonNode.class).with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY).readValue(text);
            if (root==null || !root.isObject()) throw new ChatFailure(ChatFailure.Code.INVALID_RESPONSE);
            ModelPayloadGuard.result(text,mapper.readValue(text,java.util.Map.class));
            if (mode==ChatInput.OutputMode.PERSIAN_INTENT && (!root.path("intent").isTextual()
                    || !INTENTS.contains(root.path("intent").asText()) || !root.path("parameters").isObject()
                    || (root.has("normalizedText") && !root.path("normalizedText").isTextual())
                    || root.size()!=(root.has("normalizedText")?3:2))) throw new ChatFailure(ChatFailure.Code.INVALID_RESPONSE);
        } catch (ChatFailure ex) { throw ex; }
        catch (RuntimeException ex) { throw new ChatFailure(ChatFailure.Code.INVALID_RESPONSE); }
    }
}
