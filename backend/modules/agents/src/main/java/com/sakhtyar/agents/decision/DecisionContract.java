package com.sakhtyar.agents.decision;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;

/** AI-13 v1, read-only decision support; no approval or execution contract. */
public final class DecisionContract {
    private DecisionContract() {}
    public static final String VERSION = "1.0";
    public static final String RULE_VERSION = "AI13_MCDA_1";
    public enum Metric { PROFIT, COST, ROI, MARGIN }
    public enum Feasibility { FEASIBLE, CONDITIONAL, NOT_FEASIBLE, INSUFFICIENT_DATA }
    public enum Confidence { UNKNOWN }
    public enum State { ELIGIBLE_FOR_COMPARISON, BLOCKED, INSUFFICIENT_DATA }
    public enum Severity { HIGH, MEDIUM, UNKNOWN }
    public enum RiskType { LEGAL, FINANCIAL, TECHNICAL, MARKET, SCHEDULE, DATA }
    public enum Constraint { BUDGET, FEASIBILITY, REGULATION_SNAPSHOT, CURRENT_LEGAL_EVIDENCE, EVIDENCE_FRESHNESS, CONSISTENCY, COMPLETE_METRICS }
    public enum Check { PASS, FAIL, UNKNOWN }
    public enum Recommendation { NO_RANKING, REVIEW_TIED_OPTIONS, REVIEW_TOP_RANKED_OPTION, ONLY_ONE_ELIGIBLE }
    public enum Scenario { CONSERVATIVE, BASE, OPTIMISTIC }
    public record Criterion(Metric metric, BigDecimal weight) {}
    public record DecisionRequest(String version, List<UUID> financialAnalysisIds, String currency,
                                  BigDecimal maxProjectCost, List<Criterion> criteria) {
        public DecisionRequest {
            financialAnalysisIds = financialAnalysisIds == null ? List.of() : List.copyOf(financialAnalysisIds);
            criteria = criteria == null ? List.of() : List.copyOf(criteria);
        }
    }
    public record Evidence(UUID financialAnalysisId, UUID feasibilityId, UUID scenarioId, UUID costSnapshotId,
                           UUID urbanEvaluationId, Instant financialAt, Instant feasibilityAt,
                           String financeVersion, String feasibilityVersion, String materialVersion) {}
    /** Narrow projection, created by a server adapter from existing immutable calculations, never request JSON. */
    public record LegalEvidence(List<UUID> currentRuleIds, int conflictCount, Instant checkedAt, boolean coverageCertified) {
        public LegalEvidence { currentRuleIds = List.copyOf(currentRuleIds); }
    }
    public record Option(UUID caseId, UUID propertyId, Evidence evidence, LegalEvidence legalEvidence, String currency, Feasibility feasibility,
                         String regulationStatus, int blockingReasons, int warnings, BigDecimal scenarioCost,
                         BigDecimal baseConstructionCost, BigDecimal revenue, BigDecimal cost,
                         BigDecimal profit, BigDecimal roi, BigDecimal margin, BigDecimal sellableAreaM2) {
        public UUID id() { return evidence.financialAnalysisId(); }
        public BigDecimal metric(Metric m) { return switch (m) {
            case PROFIT -> profit; case COST -> cost; case ROI -> roi; case MARGIN -> margin;
        }; }
    }
    public record MetricValue(Metric metric, BigDecimal value, String valueText, String unit) {}
    public record ConstraintResult(Constraint constraint, Check result, String code) {}
    public record Risk(RiskType type, Severity severity, Confidence likelihood, String code, String mitigation) {}
    public record Assumption(String code, String detail) {}
    public record Contribution(Metric metric, BigDecimal normalized, BigDecimal weighted) {}
    public record EvaluatedOption(Option option, State state, List<ConstraintResult> constraints,
                                  List<Risk> risks, List<MetricValue> metrics, List<Contribution> contributions,
                                  BigDecimal score, Integer rank) {}
    public record WeightSensitivity(Metric changedMetric, String change, List<Criterion> weights,
                                    List<UUID> topIds) {}
    public record Snapshot(String version, String ruleVersion, UUID caseId, Instant asOf,
                           DecisionRequest request, List<Option> options) {}
    public record Report(Snapshot snapshot, String snapshotSha256, UUID correlationId,
                         List<EvaluatedOption> options, List<WeightSensitivity> weightSensitivity,
                         Recommendation recommendation, List<UUID> topIds, List<Assumption> assumptions,
                         Confidence confidence, boolean humanReviewRequired, boolean modelInvoked, boolean writeEnabled) {}
    public record Shock(Scenario scenario, BigDecimal salePriceChangePercent, BigDecimal sellableAreaChangePercent,
                        BigDecimal constructionCostChangePercent) {}
    public record ScenarioRequest(String version, UUID financialAnalysisId, List<Shock> shocks) {
        public ScenarioRequest { shocks = shocks == null ? List.of() : List.copyOf(shocks); }
    }
    public record FinancialInputs(BigDecimal sellableAreaM2, BigDecimal salePricePerM2, BigDecimal otherRevenue,
                                  BigDecimal baseConstructionCost, BigDecimal additionalCost,
                                  BigDecimal financingCost, BigDecimal taxesAndFees) {}
    public record Projection(Shock assumption, BigDecimal adjustedAreaM2, BigDecimal adjustedPricePerM2,
                             BigDecimal adjustedBaseCost, BigDecimal revenue, BigDecimal cost,
                             BigDecimal profit, BigDecimal roi, BigDecimal margin) {}
    public record ScenarioReport(String version, Option baseline, FinancialInputs inputs, List<Projection> projections,
                                 Instant asOf, String snapshotSha256, UUID correlationId,
                                 boolean humanReviewRequired, boolean writeEnabled) {}
    public record Share(UUID allocationId, BigDecimal valuePercent, BigDecimal costPercent) {}
    public record Allocation(UUID allocationId, BigDecimal valuePercent, BigDecimal costPercent,
                             BigDecimal revenue, BigDecimal cost, BigDecimal net) {}
    public record NegotiationRequest(String version, UUID financialAnalysisId, List<Share> shares) {
        public NegotiationRequest { shares = shares == null ? List.of() : List.copyOf(shares); }
    }
    public record AllocationDelta(Allocation before, Allocation proposed, BigDecimal netDelta) {}
    public record NegotiationDraft(String version, Option baseline, FinancialInputs inputs, List<AllocationDelta> allocations,
                                   Instant asOf, String snapshotSha256, UUID correlationId,
                                   boolean humanReviewRequired, boolean sendEnabled, boolean writeEnabled) {}
}
