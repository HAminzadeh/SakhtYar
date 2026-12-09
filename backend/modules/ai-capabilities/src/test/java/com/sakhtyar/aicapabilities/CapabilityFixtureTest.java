package com.sakhtyar.aicapabilities;
import org.junit.jupiter.api.Test;
import com.sakhtyar.agentcontracts.AiCapabilityPort.Code;
class CapabilityFixtureTest {
 @Test void IntentDetection() { CapabilityFixtureChecks.each(Code.INTENT_DETECTION); }
 @Test void PersianExtraction() { CapabilityFixtureChecks.each(Code.ENTITY_EXTRACTION); }
 @Test void TextSummarization() { CapabilityFixtureChecks.each(Code.TEXT_SUMMARIZATION); }
 @Test void TextClassification() { CapabilityFixtureChecks.each(Code.TEXT_CLASSIFICATION); }
 @Test void FinancialExplanation() { CapabilityFixtureChecks.each(Code.TEXT_EXPLANATION); }
 @Test void QuestionGeneration() { CapabilityFixtureChecks.each(Code.QUESTION_GENERATION); }
 @Test void ResponseGeneration() { CapabilityFixtureChecks.each(Code.RESPONSE_GENERATION); }
 @Test void InconsistencyDetection() { CapabilityFixtureChecks.each(Code.INCONSISTENCY_DETECTION); }
 @Test void registry()throws Exception{CapabilityFixtureChecks.registry();}
 @Test void scope()throws Exception{CapabilityFixtureChecks.scope();}
 @Test void budget()throws Exception{CapabilityFixtureChecks.budget();}
 @Test void concurrentBudget()throws Exception{CapabilityFixtureChecks.concurrentBudget();}
 @Test void expirationAndInterrupt()throws Exception{CapabilityFixtureChecks.expirationAndInterrupt();}
 @Test void crossContext()throws Exception{CapabilityFixtureChecks.crossContext();}
}
