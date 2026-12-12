package com.sakhtyar.agents.provider;

import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.service.UserMessage;

/**
 * LangChain4j AI Service contract. Its ChatModel is supplied exclusively by
 * GatewayChatModel, which delegates to AiGateway and cannot call a provider directly.
 */
public interface PersianExtractionAiService {

    ChatResponse extract(@UserMessage String userMessage);
}
