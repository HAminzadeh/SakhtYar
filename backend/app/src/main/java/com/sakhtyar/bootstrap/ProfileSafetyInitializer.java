package com.sakhtyar.bootstrap;

import java.util.Arrays;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.Environment;

/** Fail early, before Flyway, repositories, startup runners or local infrastructure. */
public final class ProfileSafetyInitializer implements ApplicationContextInitializer<ConfigurableApplicationContext> {
    static void validate(Environment e) {
        boolean official=Arrays.stream(e.getActiveProfiles())
            .anyMatch(s->"development".equals(s)||"production".equals(s));
        if(e.matchesProfiles("local") && e.getProperty("app.dev-seed.enabled",Boolean.class,false))
            throw new IllegalStateException("Local legacy demo seed denied: set APP_DEV_SEED_ENABLED=false; use isolated TEST workspace fixtures.");
        if(!official) return;
        if(e.getProperty("app.dev-seed.enabled",Boolean.class,false))
            throw new IllegalStateException("Startup safety validation failed: app.dev-seed.enabled must be false");
        if(e.getProperty("spring.flyway.enabled",Boolean.class,false))
            throw new IllegalStateException("Startup safety validation failed: automatic Flyway must be false");
        if(e.getProperty("app.database-migration.startup-enabled",Boolean.class,false))
            throw new IllegalStateException("Startup safety validation failed: automatic database migration is local-profile only");
    }
    @Override public void initialize(ConfigurableApplicationContext context) {
        validate(context.getEnvironment());
    }
}
