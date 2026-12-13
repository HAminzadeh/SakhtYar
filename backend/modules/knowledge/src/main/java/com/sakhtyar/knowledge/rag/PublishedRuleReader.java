package com.sakhtyar.knowledge.rag;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static com.sakhtyar.knowledge.rag.RagEvidence.*;

/**
 * Read from the existing canonical publication lifecycle. No materialized index, no writes.
 */
@Repository
class PublishedRuleReader implements RagService.Source {
    static final String SQL = """
        select rel.id release_id, rel.knowledge_version_id, rel.status release_status,
               kv.status version_status, rel.source_snapshot_hash, rel.published_at,
               r.id rule_id, r.status rule_status, r.operator rule_operator, r.numeric_value,
               r.valid_from rule_from, r.valid_to rule_to,
               rv.decision, rv.subject_code, rv.verified_operator, rv.unit_code,
               rv.scope_country, rv.scope_city, rv.scope_district, rv.valid_from, rv.valid_to,
               rv.reviewed_at, rv.source_document_id approved_document_id,
               rv.source_sha256 approved_sha256, rv.source_page approved_page,
               n.id node_id, n.parent_node_id, n.node_type, n.page_from, n.page_to,
               left(n.content,4001) evidence_text, a.id artifact_id, a.content_hash artifact_sha256,
               d.id document_id, d.sha256 document_sha256, d.page_count document_pages,
               d.effective_from document_from, d.effective_to document_to, dc.category
          from knowledge_release rel
          join structured_knowledge_version kv on kv.id=rel.knowledge_version_id
          join knowledge_rule r on r.knowledge_version_id=kv.id
          join knowledge_rule_review rv on rv.rule_id=r.id
          join knowledge_source_node n on n.id=r.source_node_id
          join knowledge_source_artifact a on a.id=n.artifact_id
          join knowledge_source_document d on d.id=a.document_id
             and d.id=rv.source_document_id and d.sha256=rv.source_sha256
          join knowledge_document_classification dc on dc.document_id=d.id
         where rel.id=? and rel.status='PUBLISHED' and kv.status='PUBLISHED'
           and rel.published_at is not null and rel.published_at<=?
           and exists (select 1 from knowledge_release_component x where x.release_id=rel.id)
           and not exists (select 1 from knowledge_release_component x where x.release_id=rel.id
                           and x.compatibility_status is distinct from 'COMPATIBLE')
           and r.status='VERIFIED' and rv.decision='APPROVED' and dc.category='LAW'
           and (n.parent_node_id is null or exists (select 1 from knowledge_source_node parent
                    where parent.id=n.parent_node_id and parent.artifact_id=n.artifact_id))
           and rv.reviewed_at<=rel.published_at
           and nullif(btrim(rv.reviewer),'') is not null
           and nullif(btrim(rv.source_authority),'') is not null
           and upper(btrim(rv.scope_country))=? and lower(btrim(rv.scope_city))=lower(?)
           and (nullif(btrim(rv.scope_district),'') is null or lower(btrim(rv.scope_district))=lower(?))
           and rv.valid_from<=? and (rv.valid_to is null or rv.valid_to>=?)
           and (d.effective_from is null or d.effective_from<=?)
           and (d.effective_to is null or d.effective_to>=?)
           and rv.subject_code in ('MAX_FLOORS','MAX_FAR','MAX_COVERAGE_PERCENT','MIN_PASSAGE_WIDTH','MIN_FRONTAGE','MAX_HEIGHT')
         order by r.id
         limit 501
        """;
    private final JdbcTemplate jdbc;

    public PublishedRuleReader(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<Candidate> read(RagRequest request, LocalDate date, Instant observedAt) {
        RagAdmission admission = RagAdmission.capture();
        admission.recheck();
        List<Candidate> rows = jdbc.query(SQL, ps -> {
            ps.setQueryTimeout(5);
            ps.setMaxRows(RagRetriever.MAX_CANDIDATES + 1);
            ps.setObject(1, request.releaseId());
            ps.setTimestamp(2, Timestamp.from(observedAt));
            ps.setString(3, request.country());
            ps.setString(4, request.city());
            // Null district means only citywide evidence. No wildcard or user-generated SQL.
            ps.setString(5, request.district() == null ? "" : request.district());
            for (int i = 6; i <= 9; i++) ps.setObject(i, date);
        }, (rs, row) -> map(rs));
        admission.recheck();
        return rows;
    }

    @Override
    public Optional<String> vectorExtensionVersion() {
        RagAdmission admission = RagAdmission.capture();
        admission.recheck();
        List<String> versions = jdbc.query("select extversion from pg_extension where extname='vector'",
            ps -> {
                ps.setQueryTimeout(5);
                ps.setMaxRows(2);
            }, (rs, row) -> rs.getString(1));
        admission.recheck();
        if (versions.size() > 1) throw new IllegalStateException("RAG_VECTOR_METADATA_INVALID");
        if (versions.isEmpty()) return Optional.empty();
        String version = versions.getFirst();
        if (version == null || !version.matches("[0-9][A-Za-z0-9._+-]{0,79}"))
            throw new IllegalStateException("RAG_VECTOR_METADATA_INVALID");
        return Optional.of(version);
    }

    private static Candidate map(ResultSet rs) throws SQLException {
        Review review = new Review(rs.getString("rule_status"), rs.getString("decision"), rs.getString("category"),
            rs.getString("subject_code"), rs.getString("verified_operator"), rs.getString("rule_operator"),
            rs.getBigDecimal("numeric_value"), rs.getString("unit_code"), rs.getString("scope_country"),
            rs.getString("scope_city"), rs.getString("scope_district"), date(rs, "valid_from"), date(rs, "valid_to"),
            date(rs, "rule_from"), date(rs, "rule_to"), instant(rs, "reviewed_at"));
        Source source = new Source(uuid(rs, "node_id"), uuid(rs, "parent_node_id"), uuid(rs, "artifact_id"),
            uuid(rs, "document_id"), uuid(rs, "approved_document_id"), rs.getString("document_sha256"),
            rs.getString("approved_sha256"), rs.getString("artifact_sha256"), rs.getInt("page_from"),
            rs.getInt("page_to"), rs.getInt("approved_page"), rs.getObject("document_pages", Integer.class),
            date(rs, "document_from"), date(rs, "document_to"), rs.getString("node_type"), rs.getString("evidence_text"));
        return new Candidate(uuid(rs, "release_id"), uuid(rs, "knowledge_version_id"), uuid(rs, "rule_id"),
            rs.getString("release_status"), rs.getString("version_status"), rs.getString("source_snapshot_hash"),
            instant(rs, "published_at"), true, review, source);
    }

    private static UUID uuid(ResultSet r, String key) throws SQLException {
        return r.getObject(key, UUID.class);
    }

    private static LocalDate date(ResultSet r, String key) throws SQLException {
        return r.getObject(key, LocalDate.class);
    }

    private static Instant instant(ResultSet r, String key) throws SQLException {
        var t = r.getTimestamp(key);
        return t == null ? null : t.toInstant();
    }
}
