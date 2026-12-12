package com.sakhtyar.agents.core;

import java.util.List;
import java.util.Objects;

/**
 * Describes only the Agents actually registered in AgentRegistry.
 * Complementary business roles are mapped in the existing AI-03 role catalog;
 * they do not become duplicate AgentType values or Agent classes.
 */
public final class AgentContractCatalog {

    private AgentContractCatalog() {
    }

    public static List<AgentContractDescriptor> descriptors(AgentRegistry registry) {
        Objects.requireNonNull(registry, "registry");
        return registry.descriptors().stream()
                .map(AgentContractCatalog::from)
                .sorted((left, right) -> left.agentType().compareTo(right.agentType()))
                .toList();
    }

    private static AgentContractDescriptor from(AgentDescriptor descriptor) {
        AgentType type = descriptor.type();
        return new AgentContractDescriptor(
                type,
                descriptor.version(),
                AgentContracts.SCHEMA_VERSION,
                intents(type),
                descriptor.capabilities(),
                descriptor.inputSchema(),
                descriptor.outputSchema(),
                descriptor.requiredPermissions(),
                descriptor.timeoutSeconds(),
                ownerModule(type),
                executionMode(type),
                modelPolicy(type),
                sourcePolicy(type),
                evidencePolicy(type),
                "EXPLICIT_ONLY; MODEL_OUTPUT_IS_NOT_VERIFIED",
                "RETURN_MISSING_FIELDS_OR_NEEDS_INPUT; NEVER_SYNTHESIZE",
                "SUCCESS_PARTIAL_NEEDS_INPUT_FAILED; NEVER_PROMOTE_FAILURE_TO_SUCCESS",
                "STANDARD_AGENT_BUS_ERROR; SECURITY_AND_SCHEMA_FAILURES_ARE_NOT_FALLBACK",
                "UN_CALIBRATED_HEURISTIC; DO_NOT_INTERPRET_AS_PROBABILITY",
                type == AgentType.PERSIAN
                        ? "TYPED_PERSIAN_EXTRACTION_WITH_LEGACY_AGENT_RESULT"
                        : "LEGACY_AGENT_RESULT_MAP",
                false,
                "NO_EXTERNAL_SIDE_EFFECTS; FUTURE_EFFECTFUL_ACTIONS_REQUIRE_SCOPED_HUMAN_APPROVAL"
        );
    }

    private static List<String> intents(AgentType type) {
        return switch (type) {
            case PERSIAN -> List.of(
                    "PROPERTY_ANALYSIS", "PROPERTY_VALUATION", "BUILDABILITY_ANALYSIS",
                    "PARTNERSHIP_ANALYSIS", "CONTRACT_REVIEW", "BUILDER_MATCHING", "RESEARCH"
            );
            case PROPERTY -> List.of(
                    "PROPERTY_ANALYSIS", "PROPERTY_VALUATION",
                    "BUILDABILITY_ANALYSIS", "PARTNERSHIP_ANALYSIS"
            );
            case MUNICIPALITY, CONSTRUCTION -> List.of("BUILDABILITY_ANALYSIS");
            case VALUATION -> List.of("PROPERTY_VALUATION");
            case FINANCIAL -> List.of("PARTNERSHIP_ANALYSIS");
            case CONTRACT, LEGAL -> List.of("CONTRACT_REVIEW");
            case MATCHING -> List.of("BUILDER_MATCHING");
            case RESEARCH -> List.of("RESEARCH");
        };
    }

    private static String ownerModule(AgentType type) {
        return switch (type) {
            case PERSIAN, RESEARCH -> "agents";
            case PROPERTY -> "property";
            case MUNICIPALITY -> "regulation";
            case VALUATION -> "market-intelligence";
            case CONSTRUCTION -> "analysis";
            case FINANCIAL -> "finance";
            case CONTRACT, LEGAL -> "contract";
            case MATCHING -> "builder";
        };
    }

    private static String executionMode(AgentType type) {
        return type == AgentType.PERSIAN ? "HYBRID" : "DETERMINISTIC";
    }

    private static String modelPolicy(AgentType type) {
        return type == AgentType.PERSIAN
                ? "POLICY_AWARE_GATEWAY_ONLY; LANGCHAIN4J_AI_SERVICES_ADAPTER; NO_DIRECT_PROVIDER"
                : "DETERMINISTIC_JAVA_ONLY; NO_LLM_CALCULATION_OR_VERDICT";
    }

    private static String sourcePolicy(AgentType type) {
        return switch (type) {
            case PERSIAN -> "USER_TEXT_AND_STRUCTURED_INPUT; MODEL_PROPOSALS_REMAIN_UNVERIFIED";
            case PROPERTY -> "CASE_PROPERTY_SERVICE_AND_CASE_ACL";
            case MUNICIPALITY -> "APPROVED_REGULATION_EVIDENCE_ONLY";
            case VALUATION -> "MARKET_OBSERVATIONS_AND_COMPARABLES";
            case CONSTRUCTION -> "VERSIONED_FEASIBILITY_ASSESSMENT";
            case FINANCIAL -> "VERSIONED_FINANCIAL_ANALYSIS";
            case CONTRACT -> "PERSISTED_CONTRACT_RECORD";
            case LEGAL -> "CONTRACT_STRUCTURE_FLAGS; HUMAN_LEGAL_REVIEW_REQUIRED";
            case MATCHING -> "BUILDER_DIRECTORY_AND_MATCHING_SERVICE";
            case RESEARCH -> "INTERNAL_AGENT_RESULTS_ONLY";
        };
    }

    private static String evidencePolicy(AgentType type) {
        return type == AgentType.PERSIAN
                ? "FIELD_LEVEL_USER_ASSERTED_RULE_EXTRACTION_OR_MODEL_PROPOSAL; UNVERIFIED"
                : "DOMAIN_SOURCE_REFERENCES_AS_RETURNED; NO_SYNTHETIC_EVIDENCE";
    }
}
