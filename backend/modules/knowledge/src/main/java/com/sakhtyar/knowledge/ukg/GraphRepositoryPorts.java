package com.sakhtyar.knowledge.ukg;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static com.sakhtyar.knowledge.ukg.GraphCore.Approval;
import static com.sakhtyar.knowledge.ukg.GraphCore.Namespace;

/**
 * Persistence boundaries for UKG. Implementations must scope every operation by Namespace.
 */
public final class GraphRepositoryPorts {
    private GraphRepositoryPorts() {
    }

    public record Revision(UUID value, long sequence) {
        public Revision {
            if (value == null || sequence < 0) throw new IllegalArgumentException("invalid revision");
        }
    }

    public record StagedSnapshot(GraphSnapshots.Snapshot snapshot, Revision revision, Instant stagedAt) {
        public StagedSnapshot {
            if (snapshot == null || revision == null || stagedAt == null)
                throw new IllegalArgumentException("invalid staged snapshot");
        }
    }

    public record PublishCommand(Namespace namespace, UUID targetSnapshot, UUID expectedCurrent,
                                 String expectedContentHash, Approval approval, UUID actor, Instant at) {
        public PublishCommand {
            if (namespace == null || targetSnapshot == null || expectedContentHash == null ||
                !expectedContentHash.matches("[0-9a-f]{64}") || approval == null || actor == null || at == null)
                throw new IllegalArgumentException("invalid publish command");
            if (!expectedContentHash.equals(approval.contentHash()))
                throw new IllegalArgumentException("approval hash mismatch");
        }
    }

    public record PublishedPointer(Namespace namespace, UUID snapshotId, String contentHash,
                                   long sequence, UUID changedBy, Instant changedAt) {
    }

    /**
     * Immutable snapshots are addressed by namespace + snapshot id; never by a global id alone.
     */
    public interface SnapshotStore {
        Optional<StagedSnapshot> find(Namespace namespace, UUID snapshotId);

        StagedSnapshot stage(Namespace namespace, GraphSnapshots.Snapshot snapshot, Instant now);

        List<StagedSnapshot> history(Namespace namespace, int limit);
    }

    /**
     * Compare-and-set semantics are mandatory; implementations must make publish atomic.
     */
    public interface CurrentPointerStore {
        Optional<PublishedPointer> current(Namespace namespace);

        PublishedPointer compareAndSet(PublishCommand command);
    }

    /**
     * A single transaction boundary for snapshot persistence, pointer update and audit outbox.
     */
    public interface UnitOfWork {
        <T> T execute(Work<T> work);

        @FunctionalInterface
        interface Work<T> {
            T run(Transaction tx);
        }

        interface Transaction {
            SnapshotStore snapshots();

            CurrentPointerStore pointers();

            AuditOutbox audit();
        }
    }

    public interface AuditOutbox {
        void append(UUID eventId, Namespace namespace, UUID actor, String action,
                    String contentHash, Instant occurredAt);
    }
}
