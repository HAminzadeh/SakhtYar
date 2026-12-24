package com.sakhtyar.config;

import java.net.URI;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import org.neo4j.driver.*;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;

/** Optional graph connection; never participates in transactional database startup. */
@Service
public class GraphConnectivity {
    private final Environment env;
    public GraphConnectivity(Environment env) { this.env = env; }
    public String status() {
        if (!env.getProperty("app.ukg.graph.enabled", Boolean.class, false)) return "DISABLED";
        try {
            String endpoint = env.getRequiredProperty("app.ukg.graph.uri");
            URI uri = URI.create(endpoint);
            if (!"bolt+s".equals(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null
                    || uri.getQuery() != null || uri.getFragment() != null) return "INVALID_CONFIGURATION";
            Config config = Config.builder().withConnectionTimeout(3, TimeUnit.SECONDS)
                    .withConnectionAcquisitionTimeout(4, TimeUnit.SECONDS)
                    .withMaxConnectionPoolSize(2).withMaxTransactionRetryTime(0, TimeUnit.SECONDS).build();
            try (Driver driver = GraphDatabase.driver(endpoint, AuthTokens.basic(
                    env.getRequiredProperty("app.ukg.graph.username"),
                    env.getRequiredProperty("app.ukg.graph.password")), config);
                 Session session = driver.session(SessionConfig.builder().withDefaultAccessMode(AccessMode.READ).build())) {
                int ready = session.run("RETURN 1 AS ready", TransactionConfig.builder()
                        .withTimeout(Duration.ofSeconds(3)).build()).single().get("ready").asInt();
                return ready == 1 ? "OK" : "UNAVAILABLE";
            }
        } catch (RuntimeException ex) { return "UNAVAILABLE"; }
    }
}
