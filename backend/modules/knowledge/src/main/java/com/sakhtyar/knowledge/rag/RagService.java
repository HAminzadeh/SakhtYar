package com.sakhtyar.knowledge.rag;

import com.sakhtyar.audit.application.AuditService;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.function.LongSupplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/** A bounded synchronous admin read path. No model invocation, cache, index write or publication. */
@Service
public class RagService {
    interface Source {
        List<RagEvidence.Candidate> read(RagRequest request,LocalDate date,Instant observedAt);
        Optional<String> vectorExtensionVersion();
    }
    @FunctionalInterface interface Audit {
        void record(UUID releaseId,UUID correlationId,String status,int count,long durationMs);
    }
    public record SearchResponse(UUID correlationId,RagRetriever.Result result) { }
    public record Status(boolean adminRetrievalEnabled,boolean pgvectorInstalled,String pgvectorVersion,
                         boolean semanticEmbeddingEnabled,boolean persistentIndexEnabled,
                         String retrievalVersion,String accessPolicy) { }
    private static final long DEADLINE=Duration.ofSeconds(8).toNanos();
    private final Source source;
    private final Audit audit;
    private final boolean enabled;
    private final Clock clock;
    private final LongSupplier monotonic;
    private final Semaphore capacity=new Semaphore(1);

    @Autowired
    public RagService(Source source,AuditService audit,
                      @Value("${sakhtyar.ai.rag.admin-retrieval-enabled:false}") boolean enabled) {
        this(source,(release,correlation,status,count,duration)->audit.record("KNOWLEDGE_RELEASE",release,"RAG_RETRIEVAL",
                Map.of("agentCorrelationId",correlation,"status",status,"count",count,"durationMs",duration,
                        "readOnly",true,"scope","ADMIN_PUBLISHED","source",PersianRagRanking.VERSION)),
                enabled,Clock.systemUTC(),System::nanoTime);
    }
    RagService(Source source,Audit audit,boolean enabled,Clock clock,LongSupplier monotonic) {
        this.source=Objects.requireNonNull(source);this.audit=Objects.requireNonNull(audit);
        this.enabled=enabled;this.clock=Objects.requireNonNull(clock);this.monotonic=Objects.requireNonNull(monotonic);
    }
    public SearchResponse search(RagRequest request) {
        RagAdmission admission=RagAdmission.capture();
        if(!enabled) throw error(HttpStatus.SERVICE_UNAVAILABLE,"RAG_DISABLED");
        if(request==null) throw error(HttpStatus.BAD_REQUEST,"RAG_INVALID_REQUEST");
        if(!capacity.tryAcquire()) throw error(HttpStatus.SERVICE_UNAVAILABLE,"RAG_CAPACITY_EXHAUSTED");
        long started=monotonic.getAsLong();
        Runnable guard=()->check(admission,started);
        try {
            guard.run();
            UUID correlation=UUID.randomUUID();
            Instant observedAt=clock.instant();
            LocalDate effectiveDate=LocalDate.ofInstant(observedAt,clock.getZone());
            RagRetriever.Result result;
            try {
                // Validate bounded search syntax before touching the database.
                boolean hasSupportedSubject=!PersianRagRanking.scores(request.question(),request.mode()).isEmpty();
                guard.run();
                List<RagEvidence.Candidate> candidates=hasSupportedSubject?source.read(request,effectiveDate,observedAt):List.of();
                guard.run();
                result=RagRetriever.retrieve(request,effectiveDate,observedAt,candidates,guard);
            } catch(DataAccessException ex) {
                guard.run();
                record(request.releaseId(),correlation,"FAILED",0,started);
                throw error(HttpStatus.SERVICE_UNAVAILABLE,"RAG_SOURCE_UNAVAILABLE");
            } catch(IllegalArgumentException ex) {
                guard.run();
                throw error(HttpStatus.BAD_REQUEST,"RAG_INVALID_REQUEST");
            }
            guard.run();
            record(request.releaseId(),correlation,result.status().name(),result.hits().size(),started);
            guard.run();
            return new SearchResponse(correlation,result);
        } finally {capacity.release();}
    }
    /** Read-only extension discovery, even while retrieval is disabled; no CREATE EXTENSION. */
    public Status status() {
        RagAdmission admission=RagAdmission.capture();
        if(!capacity.tryAcquire()) throw error(HttpStatus.SERVICE_UNAVAILABLE,"RAG_CAPACITY_EXHAUSTED");
        long started=monotonic.getAsLong();
        try {
            check(admission,started);
            Optional<String> version;
            try { version=source.vectorExtensionVersion(); }
            catch(DataAccessException | IllegalStateException ex) {
                check(admission,started);throw error(HttpStatus.SERVICE_UNAVAILABLE,"RAG_VECTOR_STATUS_UNAVAILABLE");
            }
            check(admission,started);
            return new Status(enabled,version.isPresent(),version.orElse(null),false,false,
                    PersianRagRanking.VERSION,"ROLE_ADMIN+USER_MANAGE; NO_CASE_OR_TEST");
        } finally {capacity.release();}
    }
    private void record(UUID release,UUID correlation,String status,int count,long started) {
        try { audit.record(release,correlation,status,count,Math.max(0,(monotonic.getAsLong()-started)/1_000_000)); }
        catch(RuntimeException ex) { throw error(HttpStatus.SERVICE_UNAVAILABLE,"RAG_AUDIT_UNAVAILABLE"); }
    }
    private void check(RagAdmission admission,long started) {
        admission.recheck();
        if(Thread.currentThread().isInterrupted()) throw error(HttpStatus.SERVICE_UNAVAILABLE,"RAG_CANCELLED");
        if(monotonic.getAsLong()-started>=DEADLINE) throw error(HttpStatus.SERVICE_UNAVAILABLE,"RAG_DEADLINE_EXCEEDED");
    }
    private static ResponseStatusException error(HttpStatus status,String code){return new ResponseStatusException(status,code);}
}
