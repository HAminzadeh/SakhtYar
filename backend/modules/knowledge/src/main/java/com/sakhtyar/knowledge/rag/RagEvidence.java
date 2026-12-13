package com.sakhtyar.knowledge.rag;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Typed projection of the existing reviewed rule and its source node, not an independent legal source. */
public final class RagEvidence {
    private RagEvidence() { }
    public static final int MAX_QUOTE_CHARS = 4000;
    private static final Set<String> OPERATORS = Set.of("<", "<=", "=", ">=", ">");
    public enum Subject {
        MAX_FLOORS, MAX_FAR, MAX_COVERAGE_PERCENT, MIN_PASSAGE_WIDTH, MIN_FRONTAGE, MAX_HEIGHT;
        String expectedUnit() {
            return switch (this) {
                case MAX_FLOORS -> "FLOOR";
                case MAX_FAR -> "RATIO";
                case MAX_COVERAGE_PERCENT -> "PERCENT";
                default -> "M";
            };
        }
        String expectedOperator() { return name().startsWith("MIN_") ? ">=" : "<="; }
    }
    public record Review(String ruleStatus, String decision, String category, String subjectCode,
                         String operator, String ruleOperator, BigDecimal value, String unit,
                         String country, String city, String district,
                         LocalDate validFrom, LocalDate validTo, LocalDate ruleFrom, LocalDate ruleTo,
                         Instant reviewedAt) { }
    public record Source(UUID nodeId, UUID parentNodeId, UUID artifactId, UUID documentId,
                         UUID approvedDocumentId, String documentSha256, String approvedSha256,
                         String artifactSha256, int pageFrom, int pageTo, int approvedPage,
                         Integer documentPages, LocalDate documentFrom, LocalDate documentTo,
                         String nodeType, String text) { }
    public record Candidate(UUID releaseId, UUID knowledgeVersionId, UUID ruleId,
                            String releaseStatus, String versionStatus, String releaseHash,
                            Instant publishedAt, boolean compatible, Review review, Source source) { }
    public record Citation(UUID citationId, UUID releaseId, UUID knowledgeVersionId,
                           UUID sourceNodeId, UUID parentNodeId, UUID artifactId, UUID documentId,
                           String sourceSha256, String artifactSha256, String releaseSnapshotSha256,
                           String sourceNodeType, int page, String quote, String quoteSha256,
                           Subject subject, String operator, BigDecimal value, String unit,
                           String country, String city, String district, LocalDate validFrom,
                           LocalDate validTo, Instant reviewedAt, Instant publishedAt) { }

    /** Defense in depth: the SQL must already apply release, approval, scope and date filters. */
    static Optional<Citation> admit(Candidate c, RagRequest request, LocalDate date, Instant observedAt) {
        if (c == null || c.review() == null || c.source() == null) throw invalid();
        Review r = c.review(); Source s = c.source();
        if (!Objects.equals(c.releaseId(), request.releaseId()) || !"PUBLISHED".equals(c.releaseStatus())
                || !"PUBLISHED".equals(c.versionStatus()) || !c.compatible()
                || !"VERIFIED".equals(r.ruleStatus()) || !"APPROVED".equals(r.decision())
                || !"LAW".equals(r.category()) || !same(r.country(), request.country())
                || !same(r.city(), request.city())
                || (clean(r.district()) != null && !same(r.district(), request.district()))
                || r.validFrom() == null || r.validFrom().isAfter(date)
                || (r.validTo() != null && r.validTo().isBefore(date))
                || (s.documentFrom() != null && s.documentFrom().isAfter(date))
                || (s.documentTo() != null && s.documentTo().isBefore(date))) return Optional.empty();
        Subject subject;
        try { subject = Subject.valueOf(r.subjectCode()); }
        catch (IllegalArgumentException | NullPointerException ex) { return Optional.empty(); }
        if (c.ruleId() == null || c.knowledgeVersionId() == null || s.nodeId() == null || s.artifactId() == null
                || s.documentId() == null || !s.documentId().equals(s.approvedDocumentId())
                || !sha(s.documentSha256()) || !s.documentSha256().equals(s.approvedSha256())
                || !sha(s.artifactSha256()) || !sha(c.releaseHash())
                || s.approvedPage() < 1 || s.pageFrom() != s.approvedPage() || s.pageTo() != s.approvedPage()
                || (s.documentPages() != null && s.documentPages() < s.approvedPage())
                || s.nodeType() == null || !s.nodeType().matches("[A-Za-z0-9_]{1,40}")
                || s.text() == null || s.text().isBlank() || s.text().length() > MAX_QUOTE_CHARS
                || !Objects.equals(r.validFrom(), r.ruleFrom()) || !Objects.equals(r.validTo(), r.ruleTo())
                || c.publishedAt() == null || c.publishedAt().isAfter(observedAt)
                || r.reviewedAt() == null || r.reviewedAt().isAfter(c.publishedAt())
                || !OPERATORS.contains(Objects.toString(r.operator(), ""))
                || !Objects.equals(r.operator(), r.ruleOperator())
                || !subject.expectedOperator().equals(r.operator()) || !subject.expectedUnit().equals(r.unit())
                || r.value() == null || r.value().precision() > 38 || r.value().scale() < -12 || r.value().scale() > 12
                || r.value().signum() < 0) throw invalid();
        return Optional.of(new Citation(c.ruleId(), c.releaseId(), c.knowledgeVersionId(), s.nodeId(),
                s.parentNodeId(), s.artifactId(), s.documentId(), s.documentSha256(), s.artifactSha256(),
                c.releaseHash(), s.nodeType(), s.approvedPage(), s.text(), hash(s.text()), subject,
                r.operator(), r.value(), r.unit(), r.country().strip().toUpperCase(Locale.ROOT), r.city().strip(),
                clean(r.district()), r.validFrom(), r.validTo(), r.reviewedAt(), c.publishedAt()));
    }

    static String clean(String s) { return s == null || s.isBlank() ? null : s.strip(); }
    static boolean same(String a, String b) {
        a = clean(a); b = clean(b); return a != null && b != null && a.equalsIgnoreCase(b);
    }
    static boolean sha(String s) { return s != null && s.matches("[0-9a-fA-F]{64}"); }
    static String hash(String s) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8))); }
        catch (NoSuchAlgorithmException ex) { throw new IllegalStateException("RAG_HASH_UNAVAILABLE", ex); }
    }
    static IllegalStateException invalid() { return new IllegalStateException("RAG_INVALID_PROVENANCE"); }
}
