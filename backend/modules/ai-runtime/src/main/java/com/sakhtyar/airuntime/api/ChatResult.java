package com.sakhtyar.airuntime.api;

/** A null token count means unknown, not zero. Avoid logging message text. */
public record ChatResult(String text, String model, Integer inputTokens, Integer outputTokens) {
    public ChatResult {
        if (text == null || text.isBlank() || (inputTokens != null && inputTokens < 0)
                || (outputTokens != null && outputTokens < 0)) {
            throw new ChatFailure(ChatFailure.Code.INVALID_RESPONSE);
        }
    }
    @Override public String toString() { return "ChatResult[redacted]"; }
}
