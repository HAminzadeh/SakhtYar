package com.sakhtyar.agents.memory;

import com.sakhtyar.agents.security.AgentDataAdmission;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.web.server.ResponseStatusException;

/** Explicit opt-in; no background extraction, provider call, or canonical fact mutation. */
@Service
public class ConversationMemoryService {
    private final MemoryStore store;
    private final AgentDataAdmission admission;
    private final boolean enabled;
    private final Clock clock;

    @Autowired
    ConversationMemoryService(MemoryStore store, AgentDataAdmission admission,
            @Value("${sakhtyar.ai.memory.enabled:false}") boolean enabled) {
        this(store, admission, enabled, Clock.systemUTC());
    }
    ConversationMemoryService(MemoryStore store, AgentDataAdmission admission, boolean enabled, Clock clock) {
        this.store = store; this.admission = admission; this.enabled = enabled; this.clock = clock;
    }

    public record Status(String scope, UUID conversationId, UUID caseId, boolean optedIn,
                         long revision, Instant enabledSince, Integer retentionDays,
                         boolean providerIntegration, String summaryStatus) {}
    public record Snapshot(Status status, int policyVersion, Instant asOf, Instant expiresAt,
                           String trust, MemoryWindow.Window window) {}

    @Transactional(readOnly = true, timeout = 5)
    public Status status(UUID id, UUID caseId) { return view(authorized(id, caseId)); }

    @Transactional(timeout = 5)
    public Status optIn(UUID id, UUID caseId, long expectedRevision, int days) {
        var before = authorized(id, caseId);
        requireRevision(before, expectedRevision);
        if (days < 1 || days > 30) throw badRequest("MEMORY_RETENTION_INVALID");
        if (before.enabled() && before.retentionDays() == days) return view(before);
        // Changing retention begins a new consent epoch; old messages are not reintroduced.
        if (!store.compareAndSet(before, clock.instant(), days)) throw conflict();
        return view(authorized(id, caseId));
    }

    @Transactional(timeout = 5)
    public Status optOut(UUID id, UUID caseId, long expectedRevision) {
        // Permit revocation even after the operator disables new memory reads.
        var before = authorizedRecord(id, caseId);
        requireRevision(before, expectedRevision);
        if (!before.enabled()) return view(before);
        if (!store.compareAndSet(before, null, null)) throw conflict();
        return view(authorizedRecord(id, caseId));
    }

    @Transactional(readOnly = true, timeout = 5, isolation = Isolation.READ_COMMITTED)
    public Snapshot context(UUID id, UUID caseId, int budgetBytes) {
        var before = authorized(id, caseId);
        if (!before.enabled()) throw new ResponseStatusException(HttpStatus.CONFLICT, "MEMORY_OPT_IN_REQUIRED");
        try { MemoryWindow.validateBudget(budgetBytes); }
        catch (IllegalArgumentException ex) { throw badRequest("MEMORY_BUDGET_INVALID"); }
        var now = clock.instant();
        var cutoff = now.minus(before.retentionDays(), ChronoUnit.DAYS);
        if (before.enabledSince().isAfter(now)) throw conflict();
        if (before.enabledSince().isAfter(cutoff)) cutoff = before.enabledSince();
        var window = MemoryWindow.assemble(store.recent(before, cutoff, now), budgetBytes, cutoff, now);
        var after = authorized(id, caseId);
        if (!before.equals(after)) throw conflict();
        // An immutable short-lived read snapshot; clients must refetch after a policy change.
        var expiry = now.plusSeconds(60);
        if (!window.messages().isEmpty()) {
            var firstExpiry = window.messages().getFirst().createdAt().plus(before.retentionDays(), ChronoUnit.DAYS);
            if (firstExpiry.isBefore(expiry)) expiry = firstExpiry;
        }
        if (!expiry.isAfter(clock.instant())) throw conflict();
        return new Snapshot(view(after), MemoryWindow.POLICY_VERSION, now, expiry,
                "UNTRUSTED_CONVERSATION_NOT_CASE_FACTS", window);
    }

    private MemoryStore.Policy authorized(UUID id, UUID caseId) {
        admission.requireActor();
        if (!enabled) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "MEMORY_DISABLED");
        return authorizedRecord(id, caseId);
    }
    private MemoryStore.Policy authorizedRecord(UUID id, UUID caseId) {
        String actor = admission.requireActor();
        if (id == null) throw AgentDataAdmission.notFound();
        var policy = store.find(actor, id).orElseThrow(AgentDataAdmission::notFound);
        var key = policy.scope();
        if (!actor.equals(key.actor()) || !id.equals(key.conversationId()) || !Objects.equals(caseId, key.caseId()))
            throw AgentDataAdmission.notFound();
        admission.requireOwned(key.actor(), key.caseId());
        return policy;
    }
    private static Status view(MemoryStore.Policy policy) {
        return new Status("REAL", policy.scope().conversationId(), policy.scope().caseId(), policy.enabled(),
                policy.revision(), policy.enabledSince(), policy.retentionDays(), false, "NOT_GENERATED");
    }
    private static void requireRevision(MemoryStore.Policy policy, long expected) {
        if (expected < 0) throw badRequest("MEMORY_REVISION_INVALID");
        if (expected != policy.revision()) throw conflict();
    }
    private static ResponseStatusException conflict() { return new ResponseStatusException(HttpStatus.CONFLICT, "MEMORY_REVISION_OR_WINDOW_CHANGED"); }
    private static ResponseStatusException badRequest(String code) { return new ResponseStatusException(HttpStatus.BAD_REQUEST, code); }
}
