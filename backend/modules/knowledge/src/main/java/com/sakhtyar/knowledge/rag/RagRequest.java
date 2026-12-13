package com.sakhtyar.knowledge.rag;

import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

/** A bounded administrative search of a single published release; never a case or model scope. */
public record RagRequest(UUID releaseId, String country, String city, String district,
                         String question, Integer topK, Mode mode) {
    public enum Mode { LEXICAL, CHAR_NGRAM, HYBRID }
    public static final int MAX_QUESTION = 512;
    public static final int MAX_TOP_K = 8;

    public RagRequest {
        if (releaseId == null) throw invalid();
        country = label(country, 2, false).toUpperCase(Locale.ROOT);
        if (!country.matches("[A-Z]{2}")) throw invalid();
        city = label(city, 120, false);
        district = label(district, 120, true);
        if (question == null || question.length() > MAX_QUESTION || question.isBlank()
                || question.codePoints().anyMatch(c -> Character.isISOControl(c) && c != '\n' && c != '\r' && c != '\t'))
            throw invalid();
        question = question.strip();
        topK = topK == null ? 5 : topK;
        if (topK < 1 || topK > MAX_TOP_K) throw invalid();
        mode = Objects.requireNonNullElse(mode, Mode.HYBRID);
    }

    private static String label(String value, int max, boolean optional) {
        if (value == null || value.isBlank()) {
            if (optional) return null;
            throw invalid();
        }
        if (value.length() > max || value.codePoints().anyMatch(c ->
                !Character.isLetterOrDigit(c) && c != ' ' && c != '-' && c != '\u200c')) throw invalid();
        return value.strip();
    }
    static IllegalArgumentException invalid() { return new IllegalArgumentException("RAG_INVALID_REQUEST"); }
}
