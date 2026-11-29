package com.sakhtyar.bootstrap;

import java.net.URI;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.sql.Connection;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.env.Environment;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;

/** Ready-event evidence; endpoints are configured addresses, TCP probes are not health checks. */
@Component
public class LocalStartupReporter {
    private static final Logger log = LoggerFactory.getLogger(LocalStartupReporter.class);
    private final Environment environment;
    private final DataSource dataSource;

    public LocalStartupReporter(Environment environment, DataSource dataSource) {
        this.environment = environment;
        this.dataSource = dataSource;
    }

    record Endpoint(String label, String address) {}
    static String safeAddress(String raw) {
        try {
            URI uri = URI.create(raw);
            if (!("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme())
                    || "tcp".equalsIgnoreCase(uri.getScheme())) || uri.getHost() == null) return "UNAVAILABLE";
            // No user-info, query, fragment, or path (could contain credentials).
            return new URI(uri.getScheme(), null, uri.getHost(), uri.getPort(), null, null, null).toString();
        } catch (Exception ignored) { return "UNAVAILABLE"; }
    }
    static String tcpStatus(String address) {
        try {
            URI uri = URI.create(address);
            String host = uri.getHost();
            if (!List.of("localhost", "127.0.0.1", "[::1]", "::1").contains(host)) return "NOT_PROBED_NON_LOCAL";
            int port = uri.getPort();
            if (port < 0) port = "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
            try (Socket socket = new Socket()) {
                socket.connect(new InetSocketAddress(host, port), 700);
                return "TCP_REACHABLE";
            }
        } catch (Exception ignored) { return "NOT_REACHABLE_OR_UNCONFIGURED"; }
    }
    private Endpoint ep(String label, String key, String fallback) {
        return new Endpoint(label, safeAddress(environment.getProperty(key, fallback)));
    }
    @EventListener(ApplicationReadyEvent.class)
    public void onReady(ApplicationReadyEvent event) {
        if (!environment.matchesProfiles("local") || environment.matchesProfiles("development", "production")) return;
        String backendPort = environment.getProperty("local.server.port", environment.getProperty("server.port", "8080"));
        String redisHost = environment.getProperty("spring.data.redis.host", "localhost");
        String redisPort = environment.getProperty("spring.data.redis.port", "6379");
        String jdbc = environment.getProperty("spring.datasource.url", "");
        String dbAddress = safeAddress(jdbc.replaceFirst("^jdbc:postgresql:", "tcp:"));
        List<Endpoint> endpoints = List.of(
                new Endpoint("Backend", safeAddress("http://localhost:" + backendPort)),
                ep("Frontend (IDE)", "app.local-startup.frontend-url", "http://localhost:5175"),
                ep("MinIO API", "app.storage.endpoint", "http://localhost:19000"),
                ep("MinIO Console", "app.local-startup.minio-console-url", "http://localhost:19001"),
                ep("Prometheus", "app.operations.prometheus-url", "http://localhost:9090"),
                ep("Grafana", "app.operations.grafana-url", "http://localhost:13001"),
                ep("Loki", "app.operations.loki-url", "http://localhost:3100"),
                ep("Tempo", "app.operations.tempo-url", "http://localhost:3200"),
                new Endpoint("PostgreSQL", dbAddress),
                new Endpoint("Redis", safeAddress("tcp://" + redisHost + ":" + redisPort)),
                ep("Ollama", "app.ai.ollama.base-url", "http://127.0.0.1:11434"));
        var probes = endpoints.stream().map(e -> CompletableFuture.supplyAsync(() -> tcpStatus(e.address()))).toList();
        log.info("============================================================");
        log.info("SAKHTYAR LOCAL READY (ApplicationReadyEvent)");
        for (int i=0; i<endpoints.size(); i++) {
            Endpoint e=endpoints.get(i);
            log.info("{} : {} [{}]", e.label(), e.address(), probes.get(i).join());
        }
        log.info("Migration outcome: {} | lifecycle elapsed ms: {}", environment.getProperty("app.local-startup.migration-outcome", "NOT_REPORTED"), environment.getProperty("app.local-startup.migration-ms", "N/A"));
        reportDatabase();
        log.info("Legacy DevSeed on local: DISABLED (use isolated TEST workspace fixtures)");
        log.info("Startup elapsed ms: {}", event.getTimeTaken() == null ? "N/A" : event.getTimeTaken().toMillis());
        log.info("TCP reachability is not application readiness or business E2E.");
        log.info("============================================================");
    }
    private void reportDatabase() {
        try {
            var resolver = new PathMatchingResourcePatternResolver();
            var resources = resolver.getResources("classpath*:db/migration/V*__*.sql");
            int target = DatabaseMigrationPreflightInitializer.inventory(java.util.Arrays.stream(resources).map(r -> r.getFilename()).toList()).size();
            try (Connection c = dataSource.getConnection()) {
                boolean wasReadOnly = c.isReadOnly();
                try {
                    c.setReadOnly(true);
                    try (var s = c.prepareStatement("""
                         SELECT current_user, session_user, current_database(),
                                (SELECT version FROM public.flyway_schema_history WHERE success ORDER BY installed_rank DESC LIMIT 1),
                                (SELECT count(*) FROM public.flyway_schema_history WHERE NOT success),
                                NOT (r.rolsuper OR r.rolbypassrls OR r.rolcreaterole OR r.rolcreatedb OR r.rolreplication),
                                has_table_privilege(current_user,'public.flyway_schema_history','SELECT'),
                                has_table_privilege(current_user,'public.flyway_schema_history','INSERT,UPDATE,DELETE,TRUNCATE')
                         FROM pg_catalog.pg_roles r WHERE r.rolname=current_user
                         """)) {
                        s.setQueryTimeout(3);
                        try (var rs = s.executeQuery()) {
                            if (!rs.next()) { log.warn("Database identity evidence unavailable"); return; }
                            log.info("Database: {} | applied V{} | classpath target V{} | failed history rows {}", rs.getString(3),rs.getString(4),target,rs.getLong(5));
                            log.info("Runtime identity: current_user={} session_user={} non_elevated_role_flags={} history_read={} history_write={}", rs.getString(1),rs.getString(2),rs.getBoolean(6),rs.getBoolean(7),rs.getBoolean(8));
                        }
                    }
                } finally { c.setReadOnly(wasReadOnly); }
            }
        } catch (Exception ignored) { log.warn("Read-only database reporting unavailable; inspect lifecycle report privately"); }
    }
}
