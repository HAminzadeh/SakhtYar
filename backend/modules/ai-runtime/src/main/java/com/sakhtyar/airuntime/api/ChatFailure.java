package com.sakhtyar.airuntime.api;

/** Safe error codes only. Raw provider messages and causes can contain request data. */
public final class ChatFailure extends RuntimeException {
    public enum Code { INVALID_REQUEST, POLICY_DENIED, CANCELLED, TIMEOUT, RATE_LIMIT,
        AUTHENTICATION, TRANSPORT_OR_PROVIDER, INVALID_RESPONSE, OUTPUT_LIMIT }
    private final Code code;
    public ChatFailure(Code code) { super(code.name()); this.code = code; }
    public Code code() { return code; }
}
