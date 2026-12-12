package com.sakhtyar.aiinteractionhistory;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.Objects;

/** History copies only: the original conversation store is not modified. */
public final class HistoryContentPolicy {
    public enum Mode { METADATA_ONLY, REDACTED_CONTENT, ENCRYPTED_FULL_CONTENT }
    public enum Operation { MESSAGE, TOOL, FEEDBACK }
    public static final String VERSION = "history-redaction-v2";
    private final Mode message, tool, feedback;
    private final int days;
    private final SensitiveDataRedactor redactor = new SensitiveDataRedactor();

    public HistoryContentPolicy(Mode message, Mode tool, Mode feedback, int days) {
        this.message = validate(message, days);
        this.tool = validate(tool, days);
        this.feedback = validate(feedback, days);
        this.days = days;
    }
    public static HistoryContentPolicy metadataOnly() {
        return new HistoryContentPolicy(Mode.METADATA_ONLY, Mode.METADATA_ONLY, Mode.METADATA_ONLY, 0);
    }
    private static Mode validate(Mode mode, int days) {
        Objects.requireNonNull(mode);
        // Full content requires approved structured admission and external key lifecycle.
        if (mode == Mode.ENCRYPTED_FULL_CONTENT) throw new IllegalArgumentException("HISTORY_FULL_CONTENT_NOT_ADMITTED");
        if (mode == Mode.REDACTED_CONTENT && (days < 1 || days > 3650))
            throw new IllegalArgumentException("HISTORY_RETENTION_POLICY_REQUIRED");
        return mode;
    }
    public Mode mode(Operation op) {
        return switch (op) { case MESSAGE -> message; case TOOL -> tool; case FEEDBACK -> feedback; };
    }
    public String text(Operation op, String value) {
        return mode(op) == Mode.REDACTED_CONTENT && value != null ? redactor.redactText(value) : null;
    }
    public Map<String,Object> map(Operation op, Map<String,?> value) {
        return mode(op) == Mode.REDACTED_CONTENT ? redactor.redactMap(value) : Map.of();
    }
    public Instant retentionUntil(Operation op, Instant occurredAt) {
        return mode(op) == Mode.REDACTED_CONTENT ? Objects.requireNonNull(occurredAt).plus(days, ChronoUnit.DAYS) : null;
    }
}
