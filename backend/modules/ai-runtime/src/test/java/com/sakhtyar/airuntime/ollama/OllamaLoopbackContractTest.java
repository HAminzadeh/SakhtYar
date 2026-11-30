package com.sakhtyar.airuntime.ollama;

import com.sakhtyar.airuntime.api.*;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.*;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;

class OllamaLoopbackContractTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final AtomicInteger calls = new AtomicInteger();
    private final AtomicReference<String> received = new AtomicReference<>();
    private HttpServer stub;
    private URI endpoint;
    private volatile int status = 200;
    private volatile String answer = "synthetic-ok";
    private volatile boolean brokenWire;
    private volatile long delayMillis;
    private volatile String doneReason = "stop";

    @BeforeEach void start() throws Exception {
        stub = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        endpoint = URI.create("http://127.0.0.1:" + stub.getAddress().getPort());
        stub.createContext("/api/chat", exchange -> {
            try (exchange) {
                calls.incrementAndGet();
                received.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                if (delayMillis > 0) try { Thread.sleep(delayMillis); }
                catch (InterruptedException ex) { Thread.currentThread().interrupt(); return; }
                String response = brokenWire ? "not-json" : status == 200
                        ? mapper.writeValueAsString(Map.of("model", "synthetic-only", "created_at", "2026-11-30T00:00:00Z",
                            "message", Map.of("role", "assistant", "content", answer), "done", true,
                            "done_reason", doneReason, "prompt_eval_count", 7, "eval_count", 3, "total_duration", 1000))
                        : "{\"error\":\"synthetic provider error\"}";
                byte[] data = response.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(status, data.length);
                exchange.getResponseBody().write(data);
            }
        });
        stub.start();
    }
    @AfterEach void stop() { if (stub != null) stub.stop(0); }

    private LocalOllamaSettings settings(URI uri, String name, Duration timeout) {
        return new LocalOllamaSettings(uri, name, 0.1, 2048, 128, 128, 4, true, -1, false, timeout);
    }
    private ChatPort adapter(ChatAdmission policy) {
        return new LocalOllamaChatAdapter(settings(endpoint, "synthetic-only", Duration.ofSeconds(5)), policy);
    }
    private ChatPort allowed() { return adapter(() -> {}); } // synthetic test only
    private ChatInput input(ChatInput.OutputMode mode) { return new ChatInput("synthetic system", "ملک آزمایشی", mode); }
    private JsonNode request() { return mapper.readTree(received.get()); }

    @Test void textWireAndTokenUsage() {
        ChatResult result = allowed().chat(input(ChatInput.OutputMode.TEXT));
        assertEquals("synthetic-ok", result.text());
        assertEquals("synthetic-only", result.model());
        assertEquals(7, result.inputTokens()); assertEquals(3, result.outputTokens());
        JsonNode body = request(), options = body.path("options");
        assertEquals("synthetic-only", body.path("model").asText());
        assertEquals("system", body.path("messages").get(0).path("role").asText());
        assertEquals("ملک آزمایشی", body.path("messages").get(1).path("content").asText());
        assertFalse(body.path("stream").asBoolean(true));
        assertTrue(body.has("think")); assertFalse(body.path("think").asBoolean(true));
        assertTrue(body.has("truncate")); assertFalse(body.path("truncate").asBoolean(true));
        assertEquals(2048, options.path("num_ctx").asInt());
        assertEquals(128, options.path("num_predict").asInt());
        assertEquals(128, options.path("num_batch").asInt());
        assertEquals(4, options.path("num_thread").asInt());
        assertTrue(options.path("use_mmap").asBoolean(false));
        assertEquals(-1, body.path("keep_alive").asInt());
        assertEquals(0.1, options.path("temperature").asDouble(), 0.00001);
        assertEquals(1, calls.get());
    }
    @Test void jsonMode() {
        answer = "{\"ok\":true}";
        assertEquals(answer, allowed().chat(input(ChatInput.OutputMode.JSON_OBJECT)).text());
        assertEquals("json", request().path("format").asText());
    }
    @Test void intentSchemaWire() {
        answer = "{\"intent\":\"PROPERTY_ANALYSIS\",\"parameters\":{\"area\":300}}";
        assertEquals(answer, allowed().chat(input(ChatInput.OutputMode.PERSIAN_INTENT)).text());
        JsonNode schema = request().path("format");
        assertTrue(schema.isObject());
        // Compare the entire on-wire schema, not a coercion or a default value.
        JsonNode expected = mapper.readTree("""
                {
                  "type": "object",
                  "properties": {
                    "intent": {"type": "string", "enum": ["PROPERTY_ANALYSIS", "PARTNERSHIP_ANALYSIS",
                      "PROPERTY_VALUATION", "BUILDABILITY_ANALYSIS", "CONTRACT_REVIEW", "BUILDER_MATCHING", "RESEARCH"]},
                    "normalizedText": {"type": "string"},
                    "parameters": {"type": "object", "additionalProperties": true}
                  },
                  "required": ["intent", "parameters"],
                  "additionalProperties": false
                }
                """);
        assertEquals(expected, schema, "Exact synthetic Ollama format schema");
        assertEquals(1, calls.get());
    }
    @Test void rejectsNonObject() {
        answer = "[]";
        assertEquals(ChatFailure.Code.INVALID_RESPONSE, assertThrows(ChatFailure.class,
                () -> allowed().chat(input(ChatInput.OutputMode.JSON_OBJECT))).code());
        assertEquals(1, calls.get());
    }
    @Test void rejectsTrailingTokens() {
        answer = "{} {}";
        assertEquals(ChatFailure.Code.INVALID_RESPONSE, assertThrows(ChatFailure.class,
                () -> allowed().chat(input(ChatInput.OutputMode.JSON_OBJECT))).code());
    }
    @Test void rejectsUnknownIntent() {
        answer = "{\"intent\":\"UNKNOWN\",\"parameters\":{}}";
        assertEquals(ChatFailure.Code.INVALID_RESPONSE, assertThrows(ChatFailure.class,
                () -> allowed().chat(input(ChatInput.OutputMode.PERSIAN_INTENT))).code());
    }
    @Test void rejectsMissingParameters() {
        answer = "{\"intent\":\"PROPERTY_ANALYSIS\"}";
        assertEquals(ChatFailure.Code.INVALID_RESPONSE, assertThrows(ChatFailure.class,
                () -> allowed().chat(input(ChatInput.OutputMode.PERSIAN_INTENT))).code());
    }
    @Test void rejectsUnexpectedRootField() {
        answer = "{\"intent\":\"PROPERTY_ANALYSIS\",\"parameters\":{},\"unexpected\":true}";
        assertEquals(ChatFailure.Code.INVALID_RESPONSE, assertThrows(ChatFailure.class,
                () -> allowed().chat(input(ChatInput.OutputMode.PERSIAN_INTENT))).code());
        assertEquals(1, calls.get());
    }
    @Test void rejectsNonTextNormalizedText() {
        answer = "{\"intent\":\"PROPERTY_ANALYSIS\",\"parameters\":{},\"normalizedText\":42}";
        assertEquals(ChatFailure.Code.INVALID_RESPONSE, assertThrows(ChatFailure.class,
                () -> allowed().chat(input(ChatInput.OutputMode.PERSIAN_INTENT))).code());
        assertEquals(1, calls.get());
    }
    @Test void rejectsUnauthorizedBeforeNetwork() {
        assertEquals(ChatFailure.Code.POLICY_DENIED, assertThrows(ChatFailure.class,
                () -> adapter(() -> {throw new SecurityException("sensitive");}).chat(input(ChatInput.OutputMode.TEXT))).code());
        assertEquals(0, calls.get());
    }
    @Test void rejectsInterruptedBeforeNetwork() {
        ChatPort port = allowed(); Thread.currentThread().interrupt();
        try { assertEquals(ChatFailure.Code.CANCELLED, assertThrows(ChatFailure.class,
                () -> port.chat(input(ChatInput.OutputMode.TEXT))).code()); }
        finally { Thread.interrupted(); }
        assertEquals(0, calls.get());
    }
    @Test void rejectsRemoteAndCloudConfigurations() {
        assertThrows(IllegalArgumentException.class, () -> settings(URI.create("http://192.0.2.1:11434"), "synthetic-only", Duration.ofSeconds(5)));
        assertThrows(IllegalArgumentException.class, () -> settings(endpoint, "synthetic:cloud", Duration.ofSeconds(5)));
        assertThrows(IllegalArgumentException.class, () -> settings(URI.create(endpoint + "/api/chat"), "synthetic-only", Duration.ofSeconds(5)));
        assertEquals(0, calls.get());
    }
    @Test void rateLimitNoRetryAndSanitized() {
        status = 429;
        ChatFailure failure = assertThrows(ChatFailure.class, () -> allowed().chat(input(ChatInput.OutputMode.TEXT)));
        assertEquals(ChatFailure.Code.RATE_LIMIT, failure.code());
        assertNull(failure.getCause()); assertEquals("RATE_LIMIT", failure.getMessage());
        assertEquals(1, calls.get());
    }
    @Test void malformedWireNoRetry() {
        brokenWire = true;
        assertThrows(ChatFailure.class, () -> allowed().chat(input(ChatInput.OutputMode.TEXT)));
        assertEquals(1, calls.get());
    }
    @Test void timeoutNoRetry() {
        delayMillis = 2500;
        ChatPort port = new LocalOllamaChatAdapter(settings(endpoint, "synthetic-only", Duration.ofMillis(500)), () -> {});
        assertThrows(ChatFailure.class, () -> port.chat(input(ChatInput.OutputMode.TEXT)));
        assertTrue(calls.get() <= 1);
    }
    @Test void invalidInputNoNetworkAndRedacted() {
        assertThrows(ChatFailure.class, () -> new ChatInput("", " ", ChatInput.OutputMode.TEXT));
        assertFalse(input(ChatInput.OutputMode.TEXT).toString().contains("ملک"));
        assertFalse(new ChatResult("secret", "model", null, null).toString().contains("secret"));
        assertEquals(0, calls.get());
    }
}
