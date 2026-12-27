package com.sakhtyar.knowledge.ukg;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.sakhtyar.knowledge.ukg.GraphCore.*;

public class GraphCoreSmoke {
    static int passed;

    static void check(boolean b) {
        if (!b) throw new AssertionError();
        passed++;
    }

    static void reject(ErrorExpected f, GraphCore.Error code) {
        try {
            f.run();
            throw new AssertionError("accepted invalid input");
        } catch (Rejected e) {
            check(e.code == code);
        }
    }

    interface ErrorExpected {
        void run();
    }

    public static void main(String[] args) {
        var ns = new Namespace(UUID.randomUUID(), UUID.randomUUID(), Scope.TEST);
        var v = new Version(ns, UUID.randomUUID(), 2, "r1");
        var now = Instant.parse("2026-01-01T00:00:00Z");
        var ev = new Evidence("fixture", "r1", hash("fixture"), 1, 2, "test", "1", 1, now, null);
        String a = stableKey(ns, "d", "repo", "ref", "a"), b = stableKey(ns, "d", "repo", "ref", "b");
        var n = new Node(v, a, Kind.RULE, null, Map.of("name", new Text("a")), ev, false);
        var m = new Node(v, b, Kind.CONCEPT, null, Map.of(), ev, false);
        var e = new Edge(v, a, Relation.CONSTRAINS, b, ev);
        var receipt = validate(v, List.of(n, m), List.of(e), now);
        check(receipt.equals(validate(v, List.of(m, n), List.of(e), now)));
        check(!a.equals(b));
        check(!hash("ab", "c").equals(hash("a", "bc")));
        check(!a.equals(stableKey(new Namespace(ns.owner(), ns.caseId(), Scope.REAL), "d", "repo", "ref", "a")));
        reject(() -> validate(v, List.of(n), List.of(e), now), GraphCore.Error.ORPHAN);
        reject(() -> validate(v, List.of(n, n), List.of(), now), GraphCore.Error.DUPLICATE);
        reject(() -> validate(v, List.of(n, m), List.of(e, e), now), GraphCore.Error.DUPLICATE);
        reject(() -> new Version(ns, UUID.randomUUID(), 99, "r1"), GraphCore.Error.INCOMPATIBLE);
        Schema.requireReadable(1);
        check(true);
        reject(() -> Schema.requireWritable(1), GraphCore.Error.INCOMPATIBLE);
        reject(() -> new Text("x".repeat(513)), GraphCore.Error.INVALID);
        reject(() -> validate(v, List.of(n, m), List.of(e), now.minusSeconds(1)), GraphCore.Error.STALE);
        reject(() -> transition(State.DRAFT, State.PUBLISHED, receipt, null), GraphCore.Error.INVALID);
        reject(() -> transition(State.REVIEWED, State.APPROVED, receipt, new Approval(UUID.randomUUID(), hash("other"))), GraphCore.Error.STALE);
        check(transition(State.REVIEWED, State.APPROVED, receipt, new Approval(UUID.randomUUID(), receipt.contentHash())) == State.APPROVED);
        System.out.println("PASS checks=" + passed);
    }
}
