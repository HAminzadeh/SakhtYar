package com.sakhtyar.agents.copilot;

import java.util.*;

/** No client supplied actor, source, permission, prompt instructions or tool arguments. */
public final class CopilotContract {
    private CopilotContract() {}
    public static final String VERSION = "1.0";
    public enum Scope { GENERAL, CASE, ADMIN }
    public enum Topic { GUIDE, KNOWLEDGE, MARKET, SUMMARY, PROPERTY, FEASIBILITY, FINANCE, REGULATION, CONTRACT, HEALTH, CONFIG }
    public enum Status { READY, NEEDS_INPUT, PARTIAL, UNAVAILABLE, NO_SOURCE, CANCELLED, FAILED }
    public record Request(UUID conversationId, UUID requestId, Scope scope, UUID caseId, Topic topic, String question) {
        public Request {
            if (conversationId == null || requestId == null || scope == null || topic == null ||
                    (scope == Scope.CASE) != (caseId != null) || !topics(scope).contains(topic) ||
                    question == null || question.isBlank() || question.length() > 1000 ||
                    question.codePoints().anyMatch(c -> Character.isISOControl(c) && c != '\n' && c != '\r' && c != '\t'))
                throw new IllegalArgumentException("COPILOT_INVALID_REQUEST");
            question = question.strip();
        }
        @Override public String toString() { return "CopilotRequest[redacted]"; }
    }
    public static Set<Topic> topics(Scope s) { return switch(s) {
        case GENERAL -> EnumSet.of(Topic.GUIDE, Topic.KNOWLEDGE, Topic.MARKET);
        case CASE -> EnumSet.of(Topic.SUMMARY, Topic.PROPERTY, Topic.FEASIBILITY, Topic.FINANCE, Topic.REGULATION, Topic.CONTRACT);
        case ADMIN -> EnumSet.of(Topic.HEALTH, Topic.CONFIG);
    }; }
    public record Link(String label, String path) {}
    public record Fact(String key, String label, String value, String unit) {}
    /** A service observation, not a document quotation or a legal citation. */
    public record Evidence(String source, String version, UUID correlationId, String observedAt, String description) {}
    public record Draft(String action, List<String> fields, boolean executable) {
        public Draft { fields = List.copyOf(fields); if (executable) throw new IllegalArgumentException("COPILOT_WRITE_DISABLED"); }
    }
    public record Answer(Status status, String text, List<Fact> facts, List<Evidence> evidence,
                         List<String> missingFields, List<Link> links, List<String> assumptions, Draft draft) {
        public Answer { facts=List.copyOf(facts); evidence=List.copyOf(evidence); missingFields=List.copyOf(missingFields);
            links=List.copyOf(links); assumptions=List.copyOf(assumptions); }
    }
    public record Ticket(UUID runId, UUID conversationId, UUID requestId, String version) {}
    public record Event(int sequence, String type, String text, Answer answer) {}
    public record Page(UUID runId, List<Event> events, boolean terminal) { public Page { events=List.copyOf(events); } }
}
