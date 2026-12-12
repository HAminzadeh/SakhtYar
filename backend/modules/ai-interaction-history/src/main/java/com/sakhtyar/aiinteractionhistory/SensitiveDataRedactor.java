package com.sakhtyar.aiinteractionhistory;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** Conservative, deterministic redaction for the history copy only. */
public final class SensitiveDataRedactor {
    private static final int MAX_TEXT = 8_000;
    private static final Pattern EMAIL = Pattern.compile("(?i)\\b[A-Z0-9._%+-]+@[A-Z0-9.-]+\\.[A-Z]{2,}\\b");
    private static final Pattern BEARER = Pattern.compile("(?i)\\bBearer\\s+[A-Za-z0-9._~+/-]+=*");
    private static final Pattern SECRET_ASSIGNMENT = Pattern.compile("(?i)\\b(api[_-]?key|access[_-]?token|refresh[_-]?token|password|secret|authorization)\\s*[:=]\\s*[\\\"']?[^,\\s\\\"']+");
    private static final Pattern IRAN_MOBILE = Pattern.compile("(?<!\\d)(?:(?:\\+|00)98|0)?9\\d{9}(?!\\d)");
    private static final Pattern CARD = Pattern.compile("(?<!\\d)(?:\\d[ -]?){15}\\d(?!\\d)");
    private static final Pattern NATIONAL_ID = Pattern.compile("(?<!\\d)\\d{10}(?!\\d)");
    private static final List<String> SENSITIVE_KEYS = List.of(
            "password", "passwd", "secret", "token", "authorization", "api_key", "apikey",
            "access_key", "private_key", "credential", "cookie", "session"
    );

    public String redactText(String input) {
        if (input == null || input.isEmpty()) return "";
        String value = input;
        value = BEARER.matcher(value).replaceAll("[REDACTED_SECRET]");
        value = SECRET_ASSIGNMENT.matcher(value).replaceAll("$1=[REDACTED_SECRET]");
        value = EMAIL.matcher(value).replaceAll("[REDACTED_EMAIL]");
        value = IRAN_MOBILE.matcher(value).replaceAll("[REDACTED_PHONE]");
        value = CARD.matcher(value).replaceAll("[REDACTED_CARD]");
        value = NATIONAL_ID.matcher(value).replaceAll("[REDACTED_ID]");
        if (value.length() > MAX_TEXT) value = value.substring(0, MAX_TEXT) + "…[TRUNCATED]";
        return value;
    }

    public Map<String, Object> redactMap(Map<String, ?> input) {
        if (input == null || input.isEmpty()) return Map.of();
        Map<String, Object> safe = new LinkedHashMap<>();
        int count = 0;
        for (Map.Entry<String, ?> entry : input.entrySet()) {
            if (count++ >= 50) {
                safe.put("_truncated", true);
                break;
            }
            String key = entry.getKey() == null ? "unknown" : entry.getKey();
            String normalized = key.toLowerCase(Locale.ROOT).replace('-', '_');
            boolean sensitive = SENSITIVE_KEYS.stream().anyMatch(normalized::contains);
            safe.put(key, sensitive ? "[REDACTED]" : redactValue(entry.getValue()));
        }
        return safe;
    }

    private Object redactValue(Object value) {
        if (value == null || value instanceof Number || value instanceof Boolean) return value;
        if (value instanceof CharSequence text) return redactText(text.toString());
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> converted = new LinkedHashMap<>();
            map.forEach((key, nested) -> converted.put(String.valueOf(key), nested));
            return redactMap(converted);
        }
        if (value instanceof Iterable<?> values) {
            List<Object> safe = new ArrayList<>();
            int count = 0;
            for (Object nested : values) {
                if (count++ >= 100) break;
                safe.add(redactValue(nested));
            }
            return safe;
        }
        return "[OMITTED]";
    }
}
