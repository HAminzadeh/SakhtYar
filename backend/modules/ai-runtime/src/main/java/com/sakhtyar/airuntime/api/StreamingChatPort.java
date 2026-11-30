package com.sakhtyar.airuntime.api;

import java.util.concurrent.Flow;

/** Future streaming adapters must enforce admission at subscription and cancellation. No default implementation. */
public interface StreamingChatPort {
    Flow.Publisher<String> stream(ChatInput input);
}
