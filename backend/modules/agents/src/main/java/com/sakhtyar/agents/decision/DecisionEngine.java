package com.sakhtyar.agents.decision;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

import static com.sakhtyar.agents.decision.DecisionContract.*;

/**
 * Deterministic bounded MCDA; not a legal clearance, financial calculation, or approval engine.
 */
public final class DecisionEngine {
    private DecisionEngine() {
    }

    static final BigDecimal HUNDRED = new BigDecimal("100");
    static final Duration MAX_AGE = Duration.ofDays(30);
    private static final Comparator<UUID> IDS = Comparator.comparing(UUID::toString);

    static void require(boolean valid) {
        if (!valid) throw new IllegalArgumentException("DECISION_INVALID_INPUT");
    }

    static void version(String v) {
        require(VERSION.equals(v));
    }

    static void decimal(BigDecimal x) {
        require(x != null && x.precision() <= 38 && x.scale() >= -30 && x.scale() <= 12
            && (long) x.precision() - x.scale() <= 30);
    }

    static void nonnegative(BigDecimal x) {
        decimal(x);
        require(x.signum() >= 0);
    }

    static void currency(String c) {
        require(c != null && c.matches("[A-Z]{3,8}"));
    }

    static String canon(BigDecimal x) {
        return x == null ? null : x.stripTrailingZeros().toPlainString();
    }

    static boolean same(BigDecimal a, BigDecimal b) {
        return a != null && b != null && a.compareTo(b) == 0;
    }

    static boolean fresh(Instant t, Instant asOf) {
        return t != null && !t.isAfter(asOf) && !t.isBefore(asOf.minus(MAX_AGE));
    }

    static boolean usable(Option o, Instant asOf) {
        return checks(o, null, asOf, List.of()).stream().allMatch(c -> c.result() == Check.PASS);
    }

    public static DecisionRequest validate(DecisionRequest r) {
        require(r != null);
        version(r.version());
        currency(r.currency());
        nonnegative(r.maxProjectCost());
        require(r.financialAnalysisIds().size() >= 2 && r.financialAnalysisIds().size() <= 12
            && new HashSet<>(r.financialAnalysisIds()).size() == r.financialAnalysisIds().size());
        require(!r.criteria().isEmpty() && r.criteria().size() <= Metric.values().length);
        Set<Metric> seen = EnumSet.noneOf(Metric.class);
        BigDecimal sum = BigDecimal.ZERO;
        for (Criterion c : r.criteria()) {
            require(c != null && c.metric() != null && seen.add(c.metric()));
            decimal(c.weight());
            require(c.weight().signum() > 0 && c.weight().scale() <= 6);
            sum = sum.add(c.weight());
        }
        require(sum.compareTo(HUNDRED) == 0);
        return new DecisionRequest(VERSION, r.financialAnalysisIds().stream().sorted(IDS).toList(), r.currency(), r.maxProjectCost(),
            r.criteria().stream().sorted(Comparator.comparing(Criterion::metric)).toList());
    }

    static void validateOption(Option o, UUID caseId, String currency) {
        require(o != null && caseId.equals(o.caseId()) && o.propertyId() != null && o.evidence() != null
            && o.id() != null && o.legalEvidence() != null && currency.equals(o.currency()) && o.feasibility() != null);
        Evidence e = o.evidence();
        require(e.feasibilityId() != null && e.scenarioId() != null && e.costSnapshotId() != null && e.urbanEvaluationId() != null);
        for (String s : Arrays.asList(e.financeVersion(), e.feasibilityVersion(), e.materialVersion(), o.regulationStatus()))
            require(s == null || s.matches("[A-Za-z0-9._-]{1,48}"));
        require(o.blockingReasons() >= 0 && o.warnings() >= 0);
        var legal = o.legalEvidence();
        require(legal.currentRuleIds().size() <= 64 && new HashSet<>(legal.currentRuleIds()).size() == legal.currentRuleIds().size() && legal.conflictCount() >= 0);
        for (BigDecimal n : Arrays.asList(o.scenarioCost(), o.baseConstructionCost(), o.revenue(), o.cost(), o.profit(), o.roi(), o.margin(), o.sellableAreaM2()))
            if (n != null) decimal(n);
    }

    private static ConstraintResult c(Constraint id, Check result, String code) {
        return new ConstraintResult(id, result, code);
    }

    static List<ConstraintResult> checks(Option o, BigDecimal budget, Instant asOf, List<Criterion> criteria) {
        List<ConstraintResult> out = new ArrayList<>();
        Evidence e = o.evidence();
        out.add(c(Constraint.BUDGET, budget == null ? Check.PASS : o.cost() == null ? Check.UNKNOWN : o.cost().compareTo(budget) > 0 ? Check.FAIL : Check.PASS, budget == null ? "NOT_APPLIED" : "MAX_PROJECT_COST"));
        out.add(c(Constraint.FEASIBILITY, o.blockingReasons() > 0 || o.feasibility() == Feasibility.NOT_FEASIBLE ? Check.FAIL :
            o.feasibility() == Feasibility.FEASIBLE && o.warnings() == 0 ? Check.PASS : Check.UNKNOWN, "PERSISTED_FEASIBILITY"));
        out.add(c(Constraint.REGULATION_SNAPSHOT, "COMPLIANT".equals(o.regulationStatus()) ? Check.PASS :
            "NON_COMPLIANT".equals(o.regulationStatus()) ? Check.FAIL : Check.UNKNOWN, "HISTORICAL_URBAN_EVALUATION"));
        var legal = o.legalEvidence();
        out.add(c(Constraint.CURRENT_LEGAL_EVIDENCE, legal.conflictCount() > 0 ? Check.FAIL : legal.coverageCertified() && !legal.currentRuleIds().isEmpty() && fresh(legal.checkedAt(), asOf) ? Check.PASS : Check.UNKNOWN, "CURRENT_LEGAL_COVERAGE"));
        out.add(c(Constraint.EVIDENCE_FRESHNESS, fresh(e.financialAt(), asOf) && fresh(e.feasibilityAt(), asOf) && !e.financialAt().isBefore(e.feasibilityAt()) ? Check.PASS : Check.UNKNOWN, "SNAPSHOT_AGE_MAX_30_DAYS"));
        boolean missing = o.scenarioCost() == null || o.baseConstructionCost() == null || o.revenue() == null || o.cost() == null || o.profit() == null || o.sellableAreaM2() == null;
        boolean consistent = !missing && same(o.scenarioCost(), o.baseConstructionCost()) && o.baseConstructionCost().signum() >= 0
            && o.revenue().signum() >= 0 && o.cost().signum() >= 0 && o.sellableAreaM2().signum() > 0
            && same(o.revenue().subtract(o.cost()), o.profit()) && o.cost().compareTo(o.baseConstructionCost()) >= 0 && "2.0".equals(e.materialVersion())
            && "1.0".equals(e.financeVersion()) && e.feasibilityVersion() != null;
        out.add(c(Constraint.CONSISTENCY, missing ? Check.UNKNOWN : consistent ? Check.PASS : Check.FAIL, "SOURCE_LINKS_AND_GOVERNED_COST"));
        boolean complete = !missing && criteria.stream().allMatch(k -> o.metric(k.metric()) != null);
        out.add(c(Constraint.COMPLETE_METRICS, complete ? Check.PASS : Check.UNKNOWN, "NO_IMPUTATION"));
        return List.copyOf(out);
    }

    private static State state(List<ConstraintResult> cs) {
        return cs.stream().anyMatch(x -> x.result() == Check.FAIL) ? State.BLOCKED :
            cs.stream().anyMatch(x -> x.result() == Check.UNKNOWN) ? State.INSUFFICIENT_DATA : State.ELIGIBLE_FOR_COMPARISON;
    }

    private static Risk risk(RiskType type, Severity severity, String code, String mitigation) {
        return new Risk(type, severity, Confidence.UNKNOWN, code, mitigation);
    }

    private static List<Risk> risks(Option o, List<ConstraintResult> checks) {
        List<Risk> r = new ArrayList<>();
        r.add(risk(RiskType.LEGAL, Severity.UNKNOWN, "CURRENT_PERMIT_UNVERIFIED", "Obtain current municipal and legal expert confirmation."));
        r.add(risk(RiskType.MARKET, Severity.UNKNOWN, "MARKET_PRICE_NOT_REVALIDATED", "Verify current comparable transactions and assumptions."));
        r.add(risk(RiskType.SCHEDULE, Severity.UNKNOWN, "SCHEDULE_NOT_EVALUATED", "Obtain an approved programme and delay assessment."));
        r.add(risk(RiskType.TECHNICAL, Severity.UNKNOWN, "SITE_DUE_DILIGENCE_REQUIRED", "Obtain technical and site investigation evidence."));
        if (o.profit() != null && o.profit().signum() < 0)
            r.add(risk(RiskType.FINANCIAL, Severity.HIGH, "NEGATIVE_PROJECTED_PROFIT", "Review financing and cost exposure."));
        for (var c : checks)
            if (c.result() != Check.PASS)
                r.add(risk(c.constraint() == Constraint.BUDGET ? RiskType.FINANCIAL : RiskType.DATA,
                    c.result() == Check.FAIL ? Severity.HIGH : Severity.UNKNOWN, c.code(), "Resolve constraint or missing evidence before ranking."));
        return List.copyOf(r);
    }

    public static Report compare(UUID caseId, DecisionRequest supplied, List<Option> suppliedOptions, Instant asOf, UUID correlation) {
        require(caseId != null && asOf != null && correlation != null && suppliedOptions != null);
        DecisionRequest r = validate(supplied);
        require(suppliedOptions.size() == r.financialAnalysisIds().size());
        Map<UUID, Option> byId = new HashMap<>();
        UUID property = null;
        for (Option o : suppliedOptions) {
            validateOption(o, caseId, r.currency());
            if (property == null) property = o.propertyId();
            require(property.equals(o.propertyId()) && byId.put(o.id(), o) == null);
        }
        require(byId.keySet().equals(new HashSet<>(r.financialAnalysisIds())));
        List<Option> options = r.financialAnalysisIds().stream().map(byId::get).toList();
        Map<UUID, List<ConstraintResult>> checks = new LinkedHashMap<>();
        List<Option> eligible = new ArrayList<>();
        for (Option o : options) {
            var cs = checks(o, r.maxProjectCost(), asOf, r.criteria());
            checks.put(o.id(), cs);
            if (state(cs) == State.ELIGIBLE_FOR_COMPARISON) eligible.add(o);
        }
        var scores = score(eligible, r.criteria());
        List<UUID> top = top(scores);
        List<EvaluatedOption> evaluated = new ArrayList<>();
        for (Option o : options) {
            var cs = checks.get(o.id());
            var s = scores.get(o.id());
            List<MetricValue> metrics = Arrays.stream(Metric.values()).map(m -> new MetricValue(m, o.metric(m), canon(o.metric(m)), m == Metric.ROI || m == Metric.MARGIN ? "PERCENT" : o.currency())).toList();
            Integer rank = s == null ? null : 1 + (int) scores.values().stream().filter(x -> x.value().compareTo(s.value()) > 0).count();
            evaluated.add(new EvaluatedOption(o, state(cs), cs, risks(o, cs), metrics, s == null ? List.of() : s.contributions(), s == null ? null : s.value(), rank));
        }
        evaluated.sort(Comparator.comparing(EvaluatedOption::rank, Comparator.nullsLast(Comparator.naturalOrder())).thenComparing(x -> x.option().id(), IDS));
        List<WeightSensitivity> sensitivity = new ArrayList<>();
        if (eligible.size() > 1) for (Criterion changed : r.criteria())
            for (String factor : List.of("0.8", "1.2")) {
                List<Criterion> weights = r.criteria().stream().map(x -> new Criterion(x.metric(), x.metric() == changed.metric() ? x.weight().multiply(new BigDecimal(factor)) : x.weight())).toList();
                sensitivity.add(new WeightSensitivity(changed.metric(), factor, weights, top(score(eligible, weights))));
            }
        var snapshot = new Snapshot(VERSION, RULE_VERSION, caseId, asOf, r, options);
        Recommendation recommendation = eligible.isEmpty() ? Recommendation.NO_RANKING : eligible.size() == 1 ? Recommendation.ONLY_ONE_ELIGIBLE :
            top.size() > 1 ? Recommendation.REVIEW_TIED_OPTIONS : Recommendation.REVIEW_TOP_RANKED_OPTION;
        return new Report(snapshot, snapshotHash(snapshot), correlation, List.copyOf(evaluated), List.copyOf(sensitivity), recommendation, top,
            List.of(new Assumption("HISTORICAL_SNAPSHOTS", "Persisted calculations only; no current legal or market verification."),
                new Assumption("MIN_MAX", "Normalize eligible options only; equal metric values yield 0.5; cost is minimized."),
                new Assumption("WEIGHT_SENSITIVITY", "One weight multiplied by 0.8 or 1.2; scores divide by new total weight."),
                new Assumption("HUMAN_REVIEW", "No final selection, approval, model call, or write.")), Confidence.UNKNOWN, true, false, false);
    }

    private record Score(BigDecimal value, List<Contribution> contributions) {
    }

    private static Map<UUID, Score> score(List<Option> options, List<Criterion> weights) {
        Map<UUID, Score> result = new LinkedHashMap<>();
        if (options.isEmpty()) return result;
        BigDecimal total = weights.stream().map(Criterion::weight).reduce(BigDecimal.ZERO, BigDecimal::add);
        for (Option o : options) {
            List<Contribution> cs = new ArrayList<>();
            BigDecimal sum = BigDecimal.ZERO;
            for (var k : weights) {
                BigDecimal min = options.stream().map(x -> x.metric(k.metric())).min(BigDecimal::compareTo).orElseThrow(), max = options.stream().map(x -> x.metric(k.metric())).max(BigDecimal::compareTo).orElseThrow();
                BigDecimal norm = same(min, max) ? new BigDecimal("0.5") : (k.metric() == Metric.COST ? max.subtract(o.metric(k.metric())) : o.metric(k.metric()).subtract(min)).divide(max.subtract(min), 18, RoundingMode.HALF_EVEN);
                BigDecimal weighted = norm.multiply(k.weight()).divide(total, 18, RoundingMode.HALF_EVEN);
                sum = sum.add(weighted);
                cs.add(new Contribution(k.metric(), norm, weighted));
            }
            result.put(o.id(), new Score(sum.setScale(12, RoundingMode.HALF_EVEN), List.copyOf(cs)));
        }
        return result;
    }

    private static List<UUID> top(Map<UUID, Score> scores) {
        var best = scores.values().stream().map(Score::value).max(BigDecimal::compareTo);
        return best.isEmpty() ? List.of() : scores.entrySet().stream().filter(e -> same(e.getValue().value(), best.get())).map(Map.Entry::getKey).sorted(IDS).toList();
    }

    /**
     * Canonical length-prefixed UTF-8 fields, versioned and independent of locale/JSON serialization.
     */
    static final class Digest {
        private final MessageDigest md;

        Digest() {
            try {
                md = MessageDigest.getInstance("SHA-256");
            } catch (java.security.NoSuchAlgorithmException e) {
                throw new IllegalStateException(e);
            }
        }

        Digest field(Object x) {
            String s = x instanceof BigDecimal d ? canon(d) : x == null ? null : x.toString();
            byte[] b = s == null ? new byte[0] : s.getBytes(StandardCharsets.UTF_8);
            md.update(java.nio.ByteBuffer.allocate(4).putInt(s == null ? -1 : b.length).array());
            md.update(b);
            return this;
        }

        String finish() {
            return HexFormat.of().formatHex(md.digest());
        }
    }

    static Digest optionDigest(Digest d, Option o) {
        Evidence e = o.evidence();
        var legal = o.legalEvidence();
        d.field(legal.coverageCertified()).field(legal.conflictCount()).field(legal.checkedAt()).field(legal.currentRuleIds().size());
        for (UUID id : legal.currentRuleIds().stream().sorted(IDS).toList()) d.field(id);
        return d.field(o.caseId()).field(o.propertyId()).field(o.currency()).field(o.feasibility()).field(o.regulationStatus()).field(o.blockingReasons()).field(o.warnings())
            .field(e.financialAnalysisId()).field(e.feasibilityId()).field(e.scenarioId()).field(e.costSnapshotId()).field(e.urbanEvaluationId()).field(e.financialAt()).field(e.feasibilityAt()).field(e.financeVersion()).field(e.feasibilityVersion()).field(e.materialVersion())
            .field(o.scenarioCost()).field(o.baseConstructionCost()).field(o.revenue()).field(o.cost()).field(o.profit()).field(o.roi()).field(o.margin()).field(o.sellableAreaM2());
    }

    static String snapshotHash(Snapshot s) {
        Digest d = new Digest().field(s.version()).field(s.ruleVersion()).field(s.caseId()).field(s.asOf()).field(s.request().currency()).field(s.request().maxProjectCost()).field(s.request().criteria().size());
        for (var c : s.request().criteria()) d.field(c.metric()).field(c.weight());
        d.field(s.options().size());
        for (var o : s.options()) optionDigest(d, o);
        return d.finish();
    }
}
