package com.sakhtyar.aiinteractionhistory;

import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SensitiveDataRedactorTest {
    private final SensitiveDataRedactor redactor = new SensitiveDataRedactor();

    @Test
    void masksCommonContactAndCredentialPatterns() {
        String input = "mail test@example.com mobile 09123456789 card 4111111111111111 "
                + "national 1234567890 Bearer abcdefghijklmnop";
        String safe = redactor.redactText(input);
        assertFalse(safe.contains("test@example.com"));
        assertFalse(safe.contains("09123456789"));
        assertFalse(safe.contains("4111111111111111"));
        assertFalse(safe.contains("1234567890"));
        assertFalse(safe.contains("abcdefghijklmnop"));
        assertTrue(safe.contains("[REDACTED_EMAIL]"));
        assertTrue(safe.contains("[REDACTED_PHONE]"));
        assertTrue(safe.contains("[REDACTED_CARD]"));
        assertTrue(safe.contains("[REDACTED_ID]"));
        assertTrue(safe.contains("[REDACTED_SECRET]"));
    }

    @Test
    void masksSensitiveJsonKeysAndBoundsCollections() {
        Map<String, Object> safe = redactor.redactMap(Map.of(
                "api_key", "super-secret-value",
                "message", "contact test@example.com"
        ));
        assertEquals("[REDACTED]", safe.get("api_key"));
        assertFalse(String.valueOf(safe.get("message")).contains("test@example.com"));
    }

    @Test
    void truncatesLongText() {
        String safe = redactor.redactText("x".repeat(9_000));
        assertTrue(safe.length() < 8_100);
        assertTrue(safe.endsWith("…[TRUNCATED]"));
    }
}
