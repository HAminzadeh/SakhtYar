package com.sakhtyar.agents.memory;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Internal port. The production adapter reads the canonical conversation tables. */
interface MemoryStore {
    Optional<Policy> find(String actor, UUID conversationId);
    boolean compareAndSet(Policy previous, Instant enabledSince, Integer retentionDays);
    List<MemoryWindow.Entry> recent(Policy policy, Instant cutoff, Instant asOf);

    record Policy(MemoryScope scope, long revision, Instant enabledSince, Integer retentionDays) {
        public Policy {
            if (scope == null || revision < 0 || (enabledSince == null) != (retentionDays == null)
                    || (retentionDays != null && (retentionDays < 1 || retentionDays > 30)))
                throw new IllegalArgumentException("MEMORY_POLICY_INVALID");
        }
        boolean enabled() { return enabledSince != null; }
    }
}
