package com.sakhtyar.knowledge.ukg;

import java.time.Instant;
import java.util.List;
import static com.sakhtyar.knowledge.ukg.GraphCore.*;

/** Dependency-free acceptance checks for UKG-02 increments 02-01 and 02-02. */
public final class GraphSchemaAndPortsSmoke {
    private static int checks;
    private static void ok(boolean value) { if (!value) throw new AssertionError("check " + (checks+1) + " failed"); checks++; }
    private static void rejects(Runnable action) { try { action.run(); throw new AssertionError("expected rejection"); } catch (IllegalArgumentException | IllegalStateException expected) { checks++; } }
    public static void main(String[] args) {
        String c1=GraphCore.hash("migration-1"), c2=GraphCore.hash("migration-2");
        var registry=new GraphSchemaRegistry.Registry(3,List.of(
            new GraphSchemaRegistry.Migration(1,2,"UKG-02-001",c1),
            new GraphSchemaRegistry.Migration(2,3,"UKG-02-002",c2)));
        ok(registry.currentVersion()==3); ok(registry.plan(1).steps().size()==2);
        ok(registry.plan(2).steps().getFirst().id().equals("UKG-02-002"));
        ok(registry.plan(1).planHash().equals(registry.plan(1).planHash()));
        registry.requireReadable(1); registry.requireWritable(3);
        rejects(()->registry.requireWritable(2)); rejects(()->registry.requireReadable(4));
        rejects(()->new GraphSchemaRegistry.Registry(3,List.of(new GraphSchemaRegistry.Migration(1,2,"UKG-02-001",c1))));
        var ledger=new GraphMigrationLedger.InMemory(); var now=Instant.parse("2026-01-01T00:00:00Z");
        var m=new GraphSchemaRegistry.Migration(1,2,"UKG-02-001",c1);
        ok(ledger.begin(m,now).status()==GraphMigrationLedger.Status.STARTED);
        ok(ledger.complete(m.id(),c1,now.plusSeconds(1)).status()==GraphMigrationLedger.Status.APPLIED);
        ok(ledger.begin(m,now.plusSeconds(2)).status()==GraphMigrationLedger.Status.APPLIED);
        rejects(()->ledger.begin(new GraphSchemaRegistry.Migration(1,2,"UKG-02-001",c2),now));
        var m2=new GraphSchemaRegistry.Migration(2,3,"UKG-02-002",c2);
        ledger.begin(m2,now); ok(ledger.fail(m2.id(),c2,"safe failure\nline",now.plusSeconds(1)).status()==GraphMigrationLedger.Status.FAILED);
        rejects(()->ledger.complete(m2.id(),c2,now.plusSeconds(2)));
        ok(GraphRepositoryPorts.SnapshotStore.class.isInterface());
        ok(GraphRepositoryPorts.CurrentPointerStore.class.isInterface());
        ok(GraphRepositoryPorts.UnitOfWork.class.isInterface());
        System.out.println("UKG-02 02-01/02-02 PASS checks="+checks);
    }
}
