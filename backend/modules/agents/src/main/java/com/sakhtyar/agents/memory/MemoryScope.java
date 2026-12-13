package com.sakhtyar.agents.memory;

import java.util.Objects;
import java.util.UUID;

/** Internal key for the existing REAL conversation store. Never deserialized from a client. */
record MemoryScope(String actor, UUID caseId, UUID conversationId) {
    MemoryScope {
        if (actor == null || actor.isBlank() || actor.length() > 150)
            throw new IllegalArgumentException("MEMORY_ACTOR_INVALID");
        Objects.requireNonNull(conversationId, "conversationId");
    }
    @Override public String toString() { return "MemoryScope[REAL, redacted]"; }
}
