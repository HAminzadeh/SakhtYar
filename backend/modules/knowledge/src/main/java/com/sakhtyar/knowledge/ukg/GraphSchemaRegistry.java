package com.sakhtyar.knowledge.ukg;

import java.util.*;
import static com.sakhtyar.knowledge.ukg.GraphCore.*;

/** Deterministic schema registry. Migration steps are explicit, ordered and checksum-bound. */
public final class GraphSchemaRegistry {
    private GraphSchemaRegistry() {}
    public record Migration(int fromVersion, int toVersion, String id, String checksum) {
        public Migration {
            if (fromVersion < 1 || toVersion != fromVersion + 1 || id == null || !id.matches("[A-Z0-9][A-Z0-9._-]{2,100}") ||
                checksum == null || !checksum.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("invalid migration");
        }
    }
    public record Plan(int fromVersion, int targetVersion, List<Migration> steps, String planHash) {
        public Plan { steps = List.copyOf(steps); }
    }
    public static final class Registry {
        private final NavigableMap<Integer, Migration> bySource = new TreeMap<>();
        private final int currentVersion;
        public Registry(int currentVersion, Collection<Migration> migrations) {
            if (currentVersion < 1) throw new IllegalArgumentException("invalid current version");
            this.currentVersion = currentVersion;
            for (Migration migration : migrations) {
                if (migration.toVersion() > currentVersion || bySource.putIfAbsent(migration.fromVersion(), migration) != null)
                    throw new IllegalArgumentException("duplicate or out-of-range migration");
            }
            for (int v = 1; v < currentVersion; v++) {
                Migration m = bySource.get(v);
                if (m == null || m.toVersion() != v + 1) throw new IllegalArgumentException("migration chain has a gap at " + v);
            }
        }
        public int currentVersion() { return currentVersion; }
        public void requireReadable(int version) {
            if (version < 1 || version > currentVersion) throw new Rejected(GraphCore.Error.INCOMPATIBLE);
        }
        public void requireWritable(int version) {
            if (version != currentVersion) throw new Rejected(GraphCore.Error.INCOMPATIBLE);
        }
        public Plan plan(int fromVersion) {
            requireReadable(fromVersion);
            List<Migration> steps = new ArrayList<>();
            for (int v = fromVersion; v < currentVersion; v++) steps.add(bySource.get(v));
            List<String> fields = new ArrayList<>();
            fields.add(Integer.toString(fromVersion)); fields.add(Integer.toString(currentVersion));
            for (Migration m : steps) { fields.add(m.id()); fields.add(m.checksum()); }
            return new Plan(fromVersion, currentVersion, steps, GraphCore.hash(fields.toArray(String[]::new)));
        }
    }
}
