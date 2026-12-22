package com.sakhtyar.quality;

import static org.junit.jupiter.api.Assertions.*;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class Phase02BlockedFixtureLifecycleTest {
    @Test void all24FactoriesRemainsBlockedForEveryLifecycleOperation() {
        var engine=new BlockedFixtureLifecycle();
        for(var p:Phase02FixtureCatalog.all()) {
            var workspace=UUID.randomUUID();var run=UUID.randomUUID();
            for(var a:BlockedFixtureLifecycle.Action.values()) {
                var event=engine.perform(a,run,workspace,p.scenarioId());
                assertEquals("BLOCKED",event.state());
                assertEquals(workspace,event.fixture().workspaceId());
                assertEquals(run,event.fixture().runId());
                assertEquals(event,engine.last(event.fixture()));
            }
        }
    }
    @Test void fixtureIdStableAndDifferentRunsNotConfused() {
        var engine=new BlockedFixtureLifecycle();
        UUID w=UUID.randomUUID(), r=UUID.randomUUID();
        var one=engine.perform(BlockedFixtureLifecycle.Action.PREPARE,r,w,"E2E-14");
        var repeat=engine.perform(BlockedFixtureLifecycle.Action.PREPARE,r,w,"E2E-14");
        var other=engine.perform(BlockedFixtureLifecycle.Action.PREPARE,UUID.randomUUID(),w,"E2E-14");
        assertEquals(one.fixture().fixtureId(),repeat.fixture().fixtureId());
        assertNotEquals(one.fixture().fixtureId(),other.fixture().fixtureId());
        assertThrows(IllegalArgumentException.class,()->engine.perform(
            BlockedFixtureLifecycle.Action.TEARDOWN,r,w,"E2E-25"));
    }
}
