package com.sakhtyar.document.intelligence;

import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class DocumentIntelligenceRules {
    private DocumentIntelligenceRules() { }
    public static final String VERSION = "ai08-review-v2";
    public static final long MAX_INPUT = 25L * 1024 * 1024;
    public static final int MAX_ATTEMPTS = 3;
    private static final Map<String,String> SUFFIXES = Map.of(
        "application/pdf", ".pdf", "text/plain", ".txt",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document", ".docx",
        "image/png", ".png", "image/jpeg", ".jpg");
    public static final Set<String> CATEGORIES = Set.of("OWNERSHIP", "CONTRACT", "EDUCATION", "LAW", "PROPERTY", "ENGINEERING", "FINANCE", "UNCLASSIFIED");
    private static final Set<String> CORRECTION_KEYS = Set.of("owner", "date", "registration", "area", "amount", "note");
    public static String suffix(String mime) {
        String suffix = mime == null ? null : SUFFIXES.get(mime.toLowerCase(Locale.ROOT));
        if (suffix == null) throw new IllegalArgumentException("UNSUPPORTED_DOCUMENT_FORMAT");
        return suffix;
    }
    public static String requireHash(String hash) {
        if (hash == null || !hash.matches("[a-f0-9]{64}")) throw new IllegalArgumentException("INVALID_SOURCE_HASH");
        return hash;
    }
    public static String binding(UUID job, UUID document, String sourceHash, String kind) {
        if (job == null || document == null || !Set.of("draft", "review").contains(kind)) throw new IllegalArgumentException("INVALID_DRAFT_BINDING");
        return VERSION + ":" + job + ":" + document + ":" + requireHash(sourceHash) + ":" + kind;
    }
    public static Map<String,String> corrections(Map<String,String> proposed) {
        if (proposed == null) return Map.of();
        if (proposed.size() > CORRECTION_KEYS.size()) throw new IllegalArgumentException("INVALID_CORRECTIONS");
        for (var entry : proposed.entrySet()) {
            if (entry.getKey()==null || !CORRECTION_KEYS.contains(entry.getKey()) || entry.getValue() == null || entry.getValue().isBlank()
                    || entry.getValue().length() > 1000 || entry.getValue().indexOf(0) >= 0)
                throw new IllegalArgumentException("INVALID_CORRECTIONS");
        }
        return Map.copyOf(proposed);
    }
    public static String decision(String decision) {
        if ("ACCEPT_DRAFT".equals(decision)) return "ACCEPTED";
        if ("REJECT_DRAFT".equals(decision)) return "REJECTED";
        throw new IllegalArgumentException("INVALID_REVIEW_DECISION");
    }
    public static boolean retryable(String status, String code, int attempts) {
        if (attempts >= MAX_ATTEMPTS) return false;
        return "QUEUED".equals(status) || "CANCELLED".equals(status) ||
            ("FAILED".equals(status) && Set.of("LOCAL_PROCESS_FAILED", "PROCESS_TIMEOUT", "IO_FAILED").contains(code == null ? "" : code));
    }
}
