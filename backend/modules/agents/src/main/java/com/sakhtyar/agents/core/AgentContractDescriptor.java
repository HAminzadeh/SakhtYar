package com.sakhtyar.agents.core;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Additive, read-only contract metadata for the ten registered Agents.
 * Existing AgentDescriptor and AgentResult payloads remain backward compatible.
 */
public record AgentContractDescriptor(
        AgentType agentType,
        String agentVersion,
        String schemaVersion,
        List<String> intents,
        List<String> capabilities,
        Map<String, Object> inputSchema,
        Map<String, Object> outputSchema,
        List<String> requiredPermissions,
        int timeoutSeconds,
        String ownerModule,
        String executionMode,
        String modelPolicy,
        String sourcePolicy,
        String evidencePolicy,
        String assumptionPolicy,
        String missingFieldsPolicy,
        String statusPolicy,
        String errorPolicy,
        String confidencePolicy,
        String payloadMode,
        boolean xmlTransportEnabled,
        String sideEffectPolicy
) {
    public AgentContractDescriptor {
        Objects.requireNonNull(agentType, "agentType");
        requireText(agentVersion, "agentVersion");
        requireText(schemaVersion, "schemaVersion");
        intents = intents == null ? List.of() : List.copyOf(intents);
        capabilities = capabilities == null ? List.of() : List.copyOf(capabilities);
        inputSchema = inputSchema == null ? Map.of() : Map.copyOf(inputSchema);
        outputSchema = outputSchema == null ? Map.of() : Map.copyOf(outputSchema);
        requiredPermissions = requiredPermissions == null
                ? List.of()
                : List.copyOf(requiredPermissions);
        if (timeoutSeconds < 1) {
            throw new IllegalArgumentException("AGENT_CONTRACT_TIMEOUT_INVALID");
        }
        requireText(ownerModule, "ownerModule");
        requireText(executionMode, "executionMode");
        requireText(modelPolicy, "modelPolicy");
        requireText(sourcePolicy, "sourcePolicy");
        requireText(evidencePolicy, "evidencePolicy");
        requireText(assumptionPolicy, "assumptionPolicy");
        requireText(missingFieldsPolicy, "missingFieldsPolicy");
        requireText(statusPolicy, "statusPolicy");
        requireText(errorPolicy, "errorPolicy");
        requireText(confidencePolicy, "confidencePolicy");
        requireText(payloadMode, "payloadMode");
        requireText(sideEffectPolicy, "sideEffectPolicy");
    }

    private static void requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("AGENT_CONTRACT_" + name.toUpperCase() + "_REQUIRED");
        }
    }
}
