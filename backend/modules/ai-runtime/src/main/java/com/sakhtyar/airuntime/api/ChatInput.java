package com.sakhtyar.airuntime.api;

/** Messages are deliberately separate. No caller-provided endpoint or credentials. */
public record ChatInput(String systemMessage, String userMessage, OutputMode outputMode) {
    public ChatInput {
        systemMessage = systemMessage == null ? "" : systemMessage;
        if (userMessage == null || userMessage.isBlank() || outputMode == null
                || (long) systemMessage.length() + userMessage.length() > 65536) {
            throw new ChatFailure(ChatFailure.Code.INVALID_REQUEST);
        }
    }
    public enum OutputMode { TEXT, JSON_OBJECT, PERSIAN_INTENT }
    @Override public String toString() { return "ChatInput[redacted, mode=" + outputMode + "]"; }
}
