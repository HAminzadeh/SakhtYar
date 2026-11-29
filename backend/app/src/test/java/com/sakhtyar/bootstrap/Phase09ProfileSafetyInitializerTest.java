package com.sakhtyar.bootstrap;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import static org.junit.jupiter.api.Assertions.*;

class Phase09ProfileSafetyInitializerTest {
    @Test void developmentAndProductionRejectImplicitMutationBeforeStartup() {
        for(String profile:new String[]{"development","production"}) {
            var seed=new MockEnvironment();seed.setActiveProfiles(profile);
            seed.setProperty("app.dev-seed.enabled","true");
            assertThrows(IllegalStateException.class,()->Phase09ProfileSafetyInitializer.validate(seed));
            var flyway=new MockEnvironment();flyway.setActiveProfiles(profile);
            flyway.setProperty("spring.flyway.enabled","true");
            assertThrows(IllegalStateException.class,()->Phase09ProfileSafetyInitializer.validate(flyway));
        }
    }
    @Test void officialProfilesRejectAutomaticDatabaseMigration() {
        for(String profile:new String[]{"development","production"}) {
            var env=new MockEnvironment();env.setActiveProfiles(profile);
            env.setProperty("app.dev-seed.enabled","false");
            env.setProperty("spring.flyway.enabled","false");
            env.setProperty("app.database-migration.startup-enabled","true");
            assertThrows(IllegalStateException.class,()->Phase09ProfileSafetyInitializer.validate(env));
        }
    }
    @Test void officialProfilesWithBothGuardsDisabledAreAccepted() {
        var env=new MockEnvironment();env.setActiveProfiles("development");
        env.setProperty("app.dev-seed.enabled","false");
        env.setProperty("spring.flyway.enabled","false");
        assertDoesNotThrow(()->Phase09ProfileSafetyInitializer.validate(env));
    }
    @Test void localLegacyDemoIsBlockedBeforeInfrastructure() {
        var local=new MockEnvironment();local.setActiveProfiles("local");
        local.setProperty("app.dev-seed.enabled","true");
        assertThrows(IllegalStateException.class,()->Phase09ProfileSafetyInitializer.validate(local));
        local.setProperty("app.dev-seed.enabled","false");
        assertDoesNotThrow(()->Phase09ProfileSafetyInitializer.validate(local));
    }
    @Test void defaultLocalLegacyDemoIsBlocked() {
        var local=new MockEnvironment();local.setDefaultProfiles("local");
        local.setProperty("app.dev-seed.enabled","true");
        assertThrows(IllegalStateException.class,()->Phase09ProfileSafetyInitializer.validate(local));
    }
}
