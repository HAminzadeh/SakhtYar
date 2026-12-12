package com.sakhtyar.agents.core;

import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Field-level provenance for extracted agent data.
 *
 * Evidence emitted by language understanding is explicitly unverified. It is
 * not a substitute for domain-service validation or an approved source record.
 */
public record AgentEvidence(
        UUID id,
        String fieldPath,
        String sourceType,
        String verification,
        String extractor,
        String sourceRef,
        String sourceVersion,
        Instant observedAt
) {
    private static final Set<String> SOURCE_TYPES =
            Set.of("USER_ASSERTED", "RULE_EXTRACTION", "MODEL_PROPOSAL");

    public AgentEvidence {
        Objects.requireNonNull(id, "id");
        requireText(fieldPath, "fieldPath");
        requireText(sourceType, "sourceType");
        requireText(verification, "verification");
        requireText(extractor, "extractor");
        requireText(sourceRef, "sourceRef");
        requireText(sourceVersion, "sourceVersion");
        Objects.requireNonNull(observedAt, "observedAt");
        if (!SOURCE_TYPES.contains(sourceType)) {
            throw new IllegalArgumentException("AGENT_EVIDENCE_SOURCE_TYPE_INVALID");
        }
    }

    private static void requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("AGENT_EVIDENCE_" + name.toUpperCase() + "_REQUIRED");
        }
    }
}
