package com.sakhtyar.airuntime.api;

/** Provider-neutral synchronous chat contract. No framework or model-library types. */
public interface ChatPort {
    ChatResult chat(ChatInput input);
}
