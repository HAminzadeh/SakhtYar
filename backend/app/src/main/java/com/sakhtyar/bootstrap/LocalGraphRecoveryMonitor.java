package com.sakhtyar.bootstrap;

import com.sakhtyar.config.GraphConnectivity;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Local-only watchdog. It periodically reconciles a failed graph connection
 * and never touches PostgreSQL or graph data.
 */
@Component
@Profile("local & !production & !prod & !server & !development & !test")
public final class LocalGraphRecoveryMonitor
        implements ApplicationListener<ApplicationReadyEvent>, AutoCloseable {

    private static final long DEFAULT_INTERVAL_SECONDS = 60;
    private static final long RECONCILE_TIMEOUT_MINUTES = 15;

    private final ConfigurableEnvironment environment;
    private final GraphConnectivity graphConnectivity;
    private final AtomicBoolean reconciling = new AtomicBoolean(false);
    private volatile ScheduledExecutorService executor;
    private long retryAfter;
    private int failures;

    public LocalGraphRecoveryMonitor(
            ConfigurableEnvironment environment,
            GraphConnectivity graphConnectivity
    ) {
        this.environment = environment;
        this.graphConnectivity = graphConnectivity;
    }

    @Override
    public void onApplicationEvent(ApplicationReadyEvent event) {
        if (!environment.getProperty(
                "app.ukg.local-bootstrap.enabled", Boolean.class, true)) {
            return;
        }
        if (!environment.getProperty("app.local-infrastructure.enabled", Boolean.class, true)
                || explicitlyDisabled() || executor != null) {
            return;
        }

        long configured = environment.getProperty(
                "app.ukg.local-bootstrap.recovery-interval-seconds",
                Long.class,
                DEFAULT_INTERVAL_SECONDS
        );
        long interval = Math.max(15, configured);

        executor = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "sakhtyar-local-graph-recovery");
            thread.setDaemon(true);
            return thread;
        });
        executor.scheduleWithFixedDelay(
                this::reconcileIfDegraded,
                interval,
                interval,
                TimeUnit.SECONDS
        );
        LocalInfrastructureLog.info(
                "Neo4j local recovery monitor enabled; interval=" + interval + "s."
        );
    }

    private boolean explicitlyDisabled() {
        for (var source : environment.getPropertySources()) {
            if ("sakhtyarLocalGraphRuntime".equals(source.getName())) continue;
            Object value = source.getProperty("app.ukg.graph.enabled");
            if (value != null) return "false".equalsIgnoreCase(value.toString());
        }
        return false;
    }

    private void reconcileIfDegraded() {
        if (explicitlyDisabled() || !environment.getProperty("app.local-infrastructure.enabled", Boolean.class, true)
                || !environment.getProperty("app.ukg.local-bootstrap.enabled", Boolean.class, true)
                || System.nanoTime() - retryAfter < 0 && failures > 0) return;
        if (!reconciling.compareAndSet(false, true)) {
            return;
        }
        Process process = null;
        try {
            String status = graphConnectivity.status();
            if ("OK".equals(status)) { failures = 0; return; }
            failures = Math.min(failures + 1, 6);
            retryAfter = System.nanoTime() + TimeUnit.SECONDS.toNanos(60L << failures);
            if ("INVALID_CONFIGURATION".equals(status)) return;

            Path root = LocalInfrastructureInitializer.findProjectRoot();
            String python = environment.getProperty(
                    "app.ukg.local-bootstrap.python-executable", "python"
            );
            Path reconciler = root.resolve("scripts/ukg/ukg02_local_reconcile.py");
            process = new ProcessBuilder(
                    python, "-B", reconciler.toString(), "--root", root.toString()
            ).directory(root.toFile())
                    .redirectErrorStream(true)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .start();

            boolean finished = process.waitFor(RECONCILE_TIMEOUT_MINUTES, TimeUnit.MINUTES);
            if (!finished) {
                process.destroyForcibly();
                process.waitFor(10, TimeUnit.SECONDS);
                LocalInfrastructureLog.warn("Neo4j recovery timed out; core application remains available.");
                return;
            }
            if (process.exitValue() != 0) {
                LocalInfrastructureLog.warn("Neo4j recovery is degraded; private runtime report contains details.");
                return;
            }

            LocalInfrastructureInitializer.enableLocalGraphConnection(environment, root);
            if ("OK".equals(graphConnectivity.status())) {
                failures = 0;
                LocalInfrastructureLog.ok("Neo4j self-healing completed; authenticated Java Driver connection restored.");
            } else {
                LocalInfrastructureLog.warn("Neo4j runtime reconciled but Java Driver verification is still unavailable.");
            }
        } catch (InterruptedException ex) {
            if (process != null && process.isAlive()) {
                process.destroyForcibly();
            }
            Thread.currentThread().interrupt();
            LocalInfrastructureLog.warn("Neo4j recovery monitor interrupted.");
        } catch (Exception ex) {
            // Do not print exception messages; they can contain filesystem or process details.
            LocalInfrastructureLog.warn("Neo4j recovery attempt failed; core application remains available.");
        } finally {
            reconciling.set(false);
        }
    }

    @Override
    public void close() {
        ScheduledExecutorService current = executor;
        if (current != null) {
            current.shutdownNow();
        }
    }
}