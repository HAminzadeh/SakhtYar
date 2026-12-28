package com.sakhtyar.bootstrap;

import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import com.sakhtyar.config.GraphConnectivity;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;

public final class LocalInfrastructureInitializer
        implements ApplicationContextInitializer<ConfigurableApplicationContext> {

    private static final String COMPOSE_FILE = "compose.spring-local.yml";
    private static final Duration SHORT = Duration.ofSeconds(30);
    private static final Duration COMPOSE_TIMEOUT = Duration.ofMinutes(8);

    @Override
    public void initialize(ConfigurableApplicationContext applicationContext) {
        ConfigurableEnvironment environment = applicationContext.getEnvironment();

        if (!isLocal(environment)
                || !environment.getProperty(
                        "app.local-infrastructure.enabled",
                        Boolean.class,
                        true
                )) {
            return;
        }

        Path projectRoot = findProjectRoot();
        Path composePath = projectRoot.resolve(COMPOSE_FILE);
        DockerCommandRunner docker = new DockerCommandRunner(projectRoot);

        LocalInfrastructureLog.step("============================================================");
        LocalInfrastructureLog.step("SakhtYar local environment bootstrap started");
        LocalInfrastructureLog.step("============================================================");

        checkDocker(docker);
        preparePostgresTestImage(environment, projectRoot);
        LocalDockerImageCache cache = new LocalDockerImageCache(projectRoot, docker);
        checkImages(docker, cache, composePath);
        long serviceStart = System.nanoTime();
        List<String> services = composeServices(docker, composePath);
        LocalInfrastructureLog.step("[3/6] Resolved Compose service inventory; checking convergence...");
        startOrRepairServices(docker, composePath, services);
        validateServices(docker, composePath, services);
        LocalInfrastructureLog.info("Compose convergence and validation ms: " + (System.nanoTime() - serviceStart) / 1_000_000L);
        verifyEndpoints(docker, composePath);
        if (!environment.matchesProfiles("production", "server", "development", "test")
                && environment.getProperty("app.ukg.local-bootstrap.enabled", Boolean.class, false)) {
            try {
                var result = docker.run(Duration.ofMinutes(15),
                        environment.getProperty("app.ukg.local-bootstrap.python-executable",
                                environment.getProperty("app.database-migration.python-executable", "python")),
                        "-B", projectRoot.resolve("scripts/ukg/ukg02_local_reconcile.py").toString(),
                        "--root", projectRoot.toString());
                if (result.exitCode() == 0) {
                    result.lines().forEach(LocalInfrastructureLog::info);
                    enableLocalGraphConnection(environment, projectRoot);
                    LocalInfrastructureLog.ok("Neo4j: local self-healing and authenticated Spring Driver connection are READY.");
                } else {
                    LocalInfrastructureLog.warn("Neo4j: automatic bootstrap BLOCKED; core startup continues without graph.");
                    result.lines().forEach(LocalInfrastructureLog::warn);
                }
            } catch (IllegalStateException ex) {
                LocalInfrastructureLog.warn("Neo4j: automatic bootstrap DEGRADED; core startup continues without graph.");
            }
        }


        LocalInfrastructureLog.ok("============================================================");
        LocalInfrastructureLog.ok("Core local infrastructure is READY; observability may be degraded.");
        LocalInfrastructureLog.ok("UI (start from IntelliJ npm dev): " + LocalStartupReporter.safeAddress(environment.getProperty("app.local-startup.frontend-url", "http://localhost:5175")));
        LocalInfrastructureLog.ok("Backend configured port: " + environment.getProperty("server.port", "8080"));
        LocalInfrastructureLog.ok("============================================================");
    }

    /** Auxiliary test dependency: never replace the real database or weaken core startup gates. */
    private static void preparePostgresTestImage(ConfigurableEnvironment environment, Path projectRoot) {
        if (environment.matchesProfiles("production", "server", "development", "test")
                || !environment.getProperty("app.local-infrastructure.postgres-test-image.enabled", Boolean.class, false)) {
            return;
        }
        try {
            new PostgresTestImageCache(projectRoot).ensure(environment.getProperty(
                    "app.local-infrastructure.postgres-test-image.allow-pull", Boolean.class, true));
        } catch (java.io.IOException e) {
            LocalInfrastructureLog.warn("PostgreSQL test image unavailable; isolated tests remain blocked: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("PostgreSQL test image preparation interrupted", e);
        }
    }

    private void checkDocker(DockerCommandRunner docker) {
        LocalInfrastructureLog.step("[1/6] Checking Docker Desktop...");

        DockerCommandRunner.Result result = docker.docker(
                SHORT,
                "info"
        );

        if (result.exitCode() != 0) {
            throw new IllegalStateException(
                    "Docker Desktop is not ready. Start Docker Desktop and run SakhtYar again."
            );
        }

        LocalInfrastructureLog.ok("Docker Desktop is ready.");
    }

    private void checkImages(
            DockerCommandRunner docker,
            LocalDockerImageCache cache,
            Path composePath
    ) {
        LocalInfrastructureLog.step(
                "[2/6] Comparing required images with cached known-good images..."
        );

        DockerCommandRunner.Result result = docker.docker(
                SHORT,
                "compose",
                "-f",
                composePath.toString(),
                "config",
                "--images"
        );

        requireSuccess(result, "Could not read required images from Docker Compose.");

        List<String> images = result.lines().stream()
                .map(String::trim)
                .filter(line -> !line.isBlank())
                .distinct()
                .toList();

        for (String image : images) {
            cache.ensureKnownGoodImage(image);
        }
    }

    private void startOrRepairServices(
            DockerCommandRunner docker,
            Path composePath, List<String> allServices
    ) {
        LocalInfrastructureLog.step(
                "[4/6] Starting mandatory services first; optional observability is best-effort..."
        );

        List<String> required = allServices.stream()
                .filter(LocalInfrastructurePolicy::isRequired)
                .toList();
        for (String core : List.of("db", "redis", "minio")) {
            if (!required.contains(core)) {
                throw new IllegalStateException("Required local Compose service is missing: " + core);
            }
        }

        List<String> requiredArgs = new ArrayList<>(List.of(
                "compose", "-f", composePath.toString(), "up", "-d", "--wait",
                "--pull", "never", "--no-build"
        ));
        requiredArgs.addAll(required);
        DockerCommandRunner.Result result = docker.docker(
                COMPOSE_TIMEOUT, requiredArgs.toArray(String[]::new)
        );
        result.lines().forEach(LocalInfrastructureLog::info);
        requireSuccess(result, "Mandatory local Docker services failed to start.");

        List<String> optional = allServices.stream()
                .filter(service -> !LocalInfrastructurePolicy.isRequired(service))
                .toList();
        if (!optional.isEmpty()) {
            List<String> optionalArgs = new ArrayList<>(List.of(
                    "compose", "-f", composePath.toString(), "up", "-d",
                    "--pull", "never", "--no-build", "--no-deps"
            ));
            optionalArgs.addAll(optional);
            try {
                DockerCommandRunner.Result optionalResult = docker.docker(
                        COMPOSE_TIMEOUT, optionalArgs.toArray(String[]::new)
                );
                if (optionalResult.exitCode() != 0) {
                    LocalInfrastructureLog.warn(
                            "Optional observability startup failed; Backend startup can continue. "
                                    + "Check docker compose logs for details."
                    );
                } else {
                    LocalInfrastructureLog.ok("Optional observability containers requested.");
                }
            } catch (IllegalStateException e) {
                LocalInfrastructureLog.warn(
                        "Optional observability startup failed; Backend startup can continue. "
                                + "Inspect local Docker logs."
                );
            }
        }
        LocalInfrastructureLog.ok("Mandatory Compose startup completed.");
    }

    private void validateServices(
            DockerCommandRunner docker,
            Path composePath, List<String> services
    ) {
        LocalInfrastructureLog.step("[5/6] Validating mandatory and optional service states...");
        boolean failedRequired = false;

        for (String service : services) {
            String id = composeContainerId(docker, composePath, service);
            if (id.isBlank()) {
                if (LocalInfrastructurePolicy.isRequired(service)) {
                    LocalInfrastructureLog.error(service + ": MISSING (REQUIRED)");
                    failedRequired = true;
                } else {
                    LocalInfrastructureLog.warn(service + ": MISSING (OPTIONAL OBSERVABILITY)");
                }
                continue;
            }

            String state = containerState(docker, id);
            if (LocalInfrastructurePolicy.isRequired(service)) {
                if (LocalInfrastructurePolicy.requiredServiceIsReady(service, state)) {
                    LocalInfrastructureLog.ok(service + ": " + state);
                } else {
                    LocalInfrastructureLog.error(service + ": " + state + " (REQUIRED)");
                    failedRequired = true;
                }
            } else if (LocalInfrastructurePolicy.optionalServiceIsReady(state)) {
                LocalInfrastructureLog.ok(service + ": " + state);
            } else {
                LocalInfrastructureLog.warn(
                        service + ": " + state + " (OPTIONAL OBSERVABILITY DEGRADED). "
                                + "Read-only diagnosis: docker compose -f compose.spring-local.yml "
                                + "logs --tail 80 " + service
                );
            }
        }

        if (failedRequired) {
            throw new IllegalStateException(
                    "One or more mandatory local Docker services are not running correctly."
            );
        }
    }

    private void verifyEndpoints(
            DockerCommandRunner docker,
            Path composePath
    ) {
        LocalInfrastructureLog.step("[6/6] Checking MinIO...");
        waitForHttp(
                "MinIO",
                "http://127.0.0.1:19000/minio/health/live",
                Duration.ofSeconds(60)
        );
    }
    private static List<String> composeServices(
            DockerCommandRunner docker,
            Path composePath
    ) {
        DockerCommandRunner.Result result = docker.docker(
                SHORT,
                "compose",
                "-f",
                composePath.toString(),
                "config",
                "--services"
        );

        requireSuccess(result, "Could not read Docker Compose services.");

        return result.lines().stream()
                .map(String::trim)
                .filter(line -> !line.isBlank())
                .toList();
    }

    private static String composeContainerId(
            DockerCommandRunner docker,
            Path composePath,
            String service
    ) {
        DockerCommandRunner.Result result = docker.docker(
                SHORT,
                "compose",
                "-f",
                composePath.toString(),
                "ps",
                "-q",
                service
        );

        if (result.exitCode() != 0) {
            return "";
        }

        return result.firstLine();
    }

    private static String containerState(
            DockerCommandRunner docker,
            String containerId
    ) {
        DockerCommandRunner.Result result = docker.docker(
                SHORT,
                "inspect",
                "-f",
                "{{.State.Status}}|{{if .State.Health}}{{.State.Health.Status}}{{else}}no-healthcheck{{end}}",
                containerId
        );

        if (result.exitCode() != 0) {
            return "unknown";
        }

        return result.firstLine();
    }

    private static void waitForHttp(
            String name,
            String url,
            Duration timeout
    ) {
        LocalInfrastructureLog.step("Checking " + name + " at " + url);

        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .build();

        long deadline = System.nanoTime() + timeout.toNanos();

        while (System.nanoTime() < deadline) {
            try {
                HttpRequest request = HttpRequest.newBuilder()
                        .uri(URI.create(url))
                        .timeout(Duration.ofSeconds(3))
                        .GET()
                        .build();

                HttpResponse<Void> response = client.send(
                        request,
                        HttpResponse.BodyHandlers.discarding()
                );

                if (response.statusCode() >= 200
                        && response.statusCode() < 300) {
                    LocalInfrastructureLog.ok(name + " is reachable.");
                    return;
                }
            } catch (Exception ignored) {
            }

            try {
                Thread.sleep(Duration.ofSeconds(2));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(
                        "Interrupted while waiting for " + name,
                        e
                );
            }
        }

        throw new IllegalStateException(
                name + " did not become reachable within "
                        + timeout.toSeconds()
                        + " seconds: "
                        + url
        );
    }

    private static void requireSuccess(
            DockerCommandRunner.Result result,
            String message
    ) {
        if (result.exitCode() != 0) {
            throw new IllegalStateException(
                    message
                            + System.lineSeparator()
                            + result.joined()
            );
        }
    }

    static void enableLocalGraphConnection(
            ConfigurableEnvironment environment,
            Path projectRoot
    ) {
        try {
            Path privateDirectory = localGraphPrivateDirectory();
            Path authFile = privateDirectory.resolve("knowledge.auth").toAbsolutePath().normalize();
            Path certificate = privateDirectory.resolve("tls").resolve("public.crt").toAbsolutePath().normalize();
            Path repository = projectRoot.toRealPath();

            if (privateDirectory.toAbsolutePath().normalize().startsWith(repository)
                    || Files.isSymbolicLink(authFile)
                    || Files.isSymbolicLink(certificate)
                    || !Files.isRegularFile(authFile, java.nio.file.LinkOption.NOFOLLOW_LINKS)
                    || !Files.isRegularFile(certificate, java.nio.file.LinkOption.NOFOLLOW_LINKS)
                    || Files.size(authFile) < 20
                    || Files.size(certificate) == 0) {
                throw new IllegalStateException("Private Neo4j auth/TLS material is missing or unsafe.");
            }

            Map<String, Object> graphProperties = new LinkedHashMap<>();
            graphProperties.put("app.ukg.graph.enabled", true);
            graphProperties.put("app.ukg.graph.uri", "bolt+s://127.0.0.1:17687");
            graphProperties.put("app.ukg.graph.auth-file", authFile.toString());
            graphProperties.put("app.ukg.graph.trust-certificate", certificate.toString());

            String sourceName = "sakhtyarLocalGraphRuntime";
            environment.getPropertySources().remove(sourceName);
            environment.getPropertySources().addFirst(new MapPropertySource(sourceName, graphProperties));

            String status = new GraphConnectivity(environment).status();
            if (!"OK".equals(status)) {
                environment.getPropertySources().remove(sourceName);
                throw new IllegalStateException("Neo4j Java Driver verification failed: " + status);
            }
        } catch (java.io.IOException | RuntimeException ex) {
            throw new IllegalStateException("Could not validate private Neo4j runtime material.", ex);
        }
    }

    private static Path localGraphPrivateDirectory() {
        String override = System.getenv("UKG01_PRIVATE_DIR");
        if (override != null && !override.isBlank()) {
            return Paths.get(override).toAbsolutePath().normalize();
        }
        if (System.getProperty("os.name", "").toLowerCase().contains("win")) {
            String programData = System.getenv().getOrDefault("ProgramData", "C:\\\\ProgramData");
            return Paths.get(programData, "SakhtYar", "UKG-01", "private").toAbsolutePath().normalize();
        }
        String stateHome = System.getenv("XDG_STATE_HOME");
        Path base = stateHome == null || stateHome.isBlank()
                ? Paths.get(System.getProperty("user.home"), ".local", "state")
                : Paths.get(stateHome);
        return base.resolve("SakhtYar").resolve("UKG-01").resolve("private").toAbsolutePath().normalize();
    }
    private static boolean isLocal(ConfigurableEnvironment environment) {
        if (environment.matchesProfiles("local")) {
            return true;
        }

        String[] active = environment.getActiveProfiles();
        if (active.length == 0) {
            return Arrays.stream(environment.getDefaultProfiles())
                    .anyMatch("local"::equalsIgnoreCase);
        }

        return false;
    }

    static Path findProjectRoot() {
        Path current = Paths.get(System.getProperty("user.dir"))
                .toAbsolutePath()
                .normalize();

        for (int depth = 0; depth < 8 && current != null; depth++) {
            if (Files.isRegularFile(current.resolve(COMPOSE_FILE))) {
                return current;
            }

            current = current.getParent();
        }

        throw new IllegalStateException(
                "Could not find "
                        + COMPOSE_FILE
                        + " from working directory "
                        + System.getProperty("user.dir")
        );
    }
}