package com.sakhtyar.document.intelligence;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** JDBC state transitions are single compare-and-set statements. No plaintext draft persistence. */
@Repository
public class DocumentIntelligenceJobStore {
    private static final String META="id, document_id, source_sha256, requested_by, status, revision, attempts, updated_at, lease_until, failure_code, draft_sha256";
    private final JdbcTemplate jdbc;
    public DocumentIntelligenceJobStore(JdbcTemplate jdbc) { this.jdbc=jdbc; }
    public record Job(UUID id, UUID documentId, String sourceHash, String actor, String status, long revision,
                      int attempts, Instant updatedAt, Instant leaseUntil, String failureCode, String draftHash) {
        @Override public String toString(){return "DocumentJob[redacted,status="+status+",revision="+revision+"]";}
    }
    public record Payload(byte[] draft, String draftHash, byte[] review, String reviewHash) {
        @Override public String toString(){return "DocumentJobPayload[redacted]";}
    }
    private static Job row(ResultSet r,int i) throws SQLException {
        var lease=r.getTimestamp("lease_until");
        return new Job(r.getObject("id",UUID.class),r.getObject("document_id",UUID.class),r.getString("source_sha256"),
          r.getString("requested_by"),r.getString("status"),r.getLong("revision"),r.getInt("attempts"),
          r.getTimestamp("updated_at").toInstant(),lease==null?null:lease.toInstant(),r.getString("failure_code"),r.getString("draft_sha256"));
    }
    public Optional<Job> current(UUID document,String sha,String actor) {
        return jdbc.query("select "+META+" from case_document_intelligence_job where document_id=? and source_sha256=? and worker_version=? and requested_by=?",
                DocumentIntelligenceJobStore::row,document,sha,DocumentIntelligenceRules.VERSION,actor).stream().findFirst();
    }
    public Optional<Job> find(UUID id,UUID document,String actor) {
        return jdbc.query("select "+META+" from case_document_intelligence_job where id=? and document_id=? and requested_by=? and worker_version=?",
                DocumentIntelligenceJobStore::row,id,document,actor,DocumentIntelligenceRules.VERSION).stream().findFirst();
    }
    public int pending(String actor) {
        Integer count=jdbc.queryForObject("select count(*) from case_document_intelligence_job where requested_by=? and status in ('QUEUED','RUNNING')",Integer.class,actor);
        return count==null?0:count;
    }
    public Job create(UUID document,String sha,String actor) {
        jdbc.update("""
            insert into case_document_intelligence_job(id,document_id,source_sha256,worker_version,requested_by,status)
            values (?,?,?,?,?,'QUEUED') on conflict(document_id,source_sha256,worker_version,requested_by) do nothing
            """,UUID.randomUUID(),document,sha,DocumentIntelligenceRules.VERSION,actor);
        return current(document,sha,actor).orElseThrow(()->new IllegalStateException("JOB_CREATE_FAILED"));
    }
    public boolean claim(Job j) {
        return jdbc.update("""
            update case_document_intelligence_job set status='RUNNING', attempts=attempts+1,
                revision=revision+1, lease_until=now()+interval '10 minutes', updated_at=now(), failure_code=null
            where id=? and document_id=? and requested_by=? and revision=? and status='QUEUED' and attempts<3
            """,j.id(),j.documentId(),j.actor(),j.revision())==1;
    }
    public boolean active(Job j) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            select exists(select 1 from case_document_intelligence_job where id=? and document_id=? and requested_by=?
                and status='RUNNING' and attempts=? and lease_until>now())
            """,Boolean.class,j.id(),j.documentId(),j.actor(),j.attempts()));
    }
    public boolean resume(Job j) {
        // Retry only transient failures, cancelled jobs, or expired leases, never blocked/invalid sources.
        return jdbc.update("""
            update case_document_intelligence_job set status='QUEUED', revision=revision+1, lease_until=null,
                failure_code=null, updated_at=now()
            where id=? and document_id=? and requested_by=? and revision=? and attempts<3 and
              (status='CANCELLED' or (status='FAILED' and failure_code in ('LOCAL_PROCESS_FAILED','PROCESS_TIMEOUT','IO_FAILED'))
                or (status='RUNNING' and lease_until<=now()))
            """,j.id(),j.documentId(),j.actor(),j.revision())==1;
    }
    public boolean cancel(Job j) {
        return jdbc.update("""
            update case_document_intelligence_job set status='CANCELLED', revision=revision+1,
                lease_until=null, failure_code=null, updated_at=now()
            where id=? and document_id=? and requested_by=? and revision=? and status in ('QUEUED','RUNNING')
            """,j.id(),j.documentId(),j.actor(),j.revision())==1;
    }
    public boolean fail(Job j,String code) {
        return jdbc.update("""
            update case_document_intelligence_job set status='FAILED', failure_code=?, revision=revision+1,
                lease_until=null, updated_at=now()
            where id=? and document_id=? and requested_by=? and attempts=? and status='RUNNING'
            """,code,j.id(),j.documentId(),j.actor(),j.attempts())==1;
    }
    public boolean finish(Job j,byte[] encrypted,String digest) {
        return jdbc.update("""
            update case_document_intelligence_job set status='REVIEW_REQUIRED', draft_cipher=?, draft_sha256=?,
                revision=revision+1, lease_until=null, updated_at=now()
            where id=? and document_id=? and requested_by=? and attempts=? and status='RUNNING' and lease_until>now()
            """,encrypted,digest,j.id(),j.documentId(),j.actor(),j.attempts())==1;
    }
    public Optional<Payload> payload(Job j) {
        return jdbc.query("""
            select draft_cipher,draft_sha256,review_cipher,review_sha256 from case_document_intelligence_job
            where id=? and document_id=? and requested_by=? and revision=? and status in ('REVIEW_REQUIRED','ACCEPTED','REJECTED')
            """,(r,i)->new Payload(r.getBytes(1),r.getString(2),r.getBytes(3),r.getString(4)),
            j.id(),j.documentId(),j.actor(),j.revision()).stream().findFirst();
    }
    public boolean review(Job j,String status,byte[] encrypted,String hash) {
        return jdbc.update("""
            update case_document_intelligence_job set status=?,review_cipher=?,review_sha256=?,reviewed_at=now(),
                revision=revision+1,updated_at=now()
            where id=? and document_id=? and requested_by=? and revision=? and status='REVIEW_REQUIRED' and draft_sha256=?
            """,status,encrypted,hash,j.id(),j.documentId(),j.actor(),j.revision(),j.draftHash())==1;
    }
}
