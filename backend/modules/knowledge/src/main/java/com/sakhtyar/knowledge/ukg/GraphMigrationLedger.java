package com.sakhtyar.knowledge.ukg;

import java.time.Instant;
import java.util.*;

/** Durable ledger port plus a concurrency-safe reference implementation for tests. */
public interface GraphMigrationLedger {
    enum Status { STARTED, APPLIED, FAILED }
    record Entry(String migrationId, int fromVersion, int toVersion, String checksum,
                 Status status, Instant startedAt, Instant completedAt, String detail) {
        public Entry {
            Objects.requireNonNull(migrationId); Objects.requireNonNull(checksum); Objects.requireNonNull(status); Objects.requireNonNull(startedAt);
            if (fromVersion < 1 || toVersion != fromVersion + 1 || !checksum.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("invalid ledger entry");
            if (status == Status.APPLIED && completedAt == null) throw new IllegalArgumentException("applied migration needs completion time");
        }
    }
    Optional<Entry> find(String migrationId);
    Entry begin(GraphSchemaRegistry.Migration migration, Instant now);
    Entry complete(String migrationId, String checksum, Instant now);
    Entry fail(String migrationId, String checksum, String safeDetail, Instant now);

    /** In-memory implementation is intentionally test-only; production adapters must persist entries. */
    final class InMemory implements GraphMigrationLedger {
        private final Map<String, Entry> entries = new HashMap<>();
        @Override public synchronized Optional<Entry> find(String id) { return Optional.ofNullable(entries.get(id)); }
        @Override public synchronized Entry begin(GraphSchemaRegistry.Migration m, Instant now) {
            Entry old = entries.get(m.id());
            if (old != null) {
                if (!old.checksum().equals(m.checksum()) || old.fromVersion()!=m.fromVersion() || old.toVersion()!=m.toVersion())
                    throw new IllegalStateException("migration identity/checksum conflict");
                if (old.status()==Status.APPLIED) return old;
                throw new IllegalStateException("migration already started; recovery required");
            }
            Entry created = new Entry(m.id(),m.fromVersion(),m.toVersion(),m.checksum(),Status.STARTED,now,null,null);
            entries.put(m.id(),created); return created;
        }
        @Override public synchronized Entry complete(String id, String checksum, Instant now) {
            Entry old = required(id,checksum);
            if (old.status()==Status.APPLIED) return old;
            if (old.status()!=Status.STARTED) throw new IllegalStateException("only started migrations can complete");
            Entry next = new Entry(id,old.fromVersion(),old.toVersion(),checksum,Status.APPLIED,old.startedAt(),now,null);
            entries.put(id,next); return next;
        }
        @Override public synchronized Entry fail(String id, String checksum, String detail, Instant now) {
            Entry old = required(id,checksum);
            if (old.status()!=Status.STARTED) throw new IllegalStateException("only started migrations can fail");
            String safe = detail == null ? "unspecified" : detail.replaceAll("[\\r\\n\\t]", " ").substring(0, Math.min(160, detail.replaceAll("[\\r\\n\\t]", " ").length()));
            Entry next = new Entry(id,old.fromVersion(),old.toVersion(),checksum,Status.FAILED,old.startedAt(),now,safe);
            entries.put(id,next); return next;
        }
        private Entry required(String id,String checksum) {
            Entry old=entries.get(id); if(old==null || !old.checksum().equals(checksum)) throw new IllegalStateException("unknown migration or checksum mismatch"); return old;
        }
    }
}
