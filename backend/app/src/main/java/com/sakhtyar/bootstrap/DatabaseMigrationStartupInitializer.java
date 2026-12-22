package com.sakhtyar.bootstrap;

import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.Environment;

import java.io.IOException;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Properties;
import java.util.Map;
import org.springframework.core.env.MapPropertySource;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.regex.Pattern;

/**
 * Runs the reviewed, local-only database migration lifecycle before the read-only
 * migration preflight and before Spring creates the datasource/JPA infrastructure.
 * Production and the shared development profile can never use this initializer.
 */
public final class DatabaseMigrationStartupInitializer
        implements ApplicationContextInitializer<ConfigurableApplicationContext> {

    private static final String ENABLED = "app.database-migration.startup-enabled";
    private static final String LOCAL_ADMIN_MODE = "app.database-migration.local-admin-mode";
    private static final String RUNTIME_ROLE = "sakhtyar_runtime";
    private static final Pattern LOCAL_DATABASE_URL = Pattern.compile(
            "^jdbc:postgresql://(?:localhost|127\\.0\\.0\\.1):5432/sakhtyar$",
            Pattern.CASE_INSENSITIVE
    );
    private static final String MIGRATION_RUNNER = "scripts/database/startup_migration.py";
    private static final String COMPOSE_FILE = "compose.spring-local.yml";

    static boolean enabled(Environment environment) {
        return environment.getProperty(ENABLED, Boolean.class, false);
    }

    static boolean localAdminMode(Environment environment) {
        return environment.getProperty(LOCAL_ADMIN_MODE, Boolean.class, false);
    }

    static void validate(Environment environment) {
        if (!enabled(environment)) return;

        if (!environment.matchesProfiles("local")
                || environment.matchesProfiles("development", "production")) {
            throw new IllegalStateException(
                    "Automatic database migration is restricted to the isolated local profile."
            );
        }

        if (environment.getProperty("spring.flyway.enabled", Boolean.class, false)) {
            throw new IllegalStateException(
                    "Keep spring.flyway.enabled=false; SakhtYar uses the guarded migration lifecycle."
            );
        }

        String url = environment.getProperty("spring.datasource.url", "");
        if (!LOCAL_DATABASE_URL.matcher(url).matches()) {
            throw new IllegalStateException(
                    "Automatic migration refused: local profile datasource must target "
                            + "localhost:5432/sakhtyar. No remote database will be migrated."
            );
        }

    }

    @Override
    public void initialize(ConfigurableApplicationContext context) {
        Environment environment = context.getEnvironment();
        if (!enabled(environment)) return;
        validate(environment);

        Path root = findProjectRoot(Paths.get(System.getProperty("user.dir")));
        Path runner = root.resolve(MIGRATION_RUNNER);
        if (!Files.isRegularFile(runner) || !Files.isRegularFile(root.resolve(COMPOSE_FILE))) {
            throw new IllegalStateException(
                    "Automatic migration could not locate the SakhtYar repository root "
                            + "or local Compose file. Start IntelliJ from the project workspace."
            );
        }

        String python = environment.getProperty(
                "app.database-migration.python-executable", "python"
        ).trim();
        if (python.isEmpty()) python = "python";

        String runtimeUser = environment.getProperty("spring.datasource.username", "");
        String runtimePassword = environment.getProperty("spring.datasource.password", "");
        boolean localAdminMode = localAdminMode(environment);
        String migrationRole = localAdminMode ? runtimeUser : RUNTIME_ROLE;
        if (localAdminMode && (runtimeUser.isBlank() || runtimePassword.isBlank())) {
            throw new IllegalStateException(
                    "Local database-owner mode requires the local datasource username and password."
            );
        }
        ProcessBuilder builder = new ProcessBuilder(
                python,
                "-B",
                runner.toString(),
                "--root", root.toString(),
                "--profile", "local",
                "--runtime-role", migrationRole,
                "--app-runtime-user", runtimeUser,
                "--app-runtime-password-present", Boolean.toString(!runtimePassword.isBlank())
        );
        if (localAdminMode) {
            builder.command().add("--local-admin-mode");
        }
        builder.directory(root.toFile());
        // The reviewed lifecycle emits sanitized gates; raw Flyway logs remain private.
        builder.redirectErrorStream(true);
        builder.environment().put("PYTHONUNBUFFERED", "1");
        builder.environment().put("PYTHONIOENCODING", "utf-8");
        builder.environment().put("SAKHTYAR_STARTUP_MIGRATION_PROFILE", "local");
        if (localAdminMode) {
            // Keep credentials out of argv and logs; the child uses the same account as Spring.
            builder.environment().put("SAKHTYAR_FLYWAY_USER", runtimeUser);
            builder.environment().put("SAKHTYAR_FLYWAY_PASSWORD", runtimePassword);
        }

        System.out.println("[SakhtYar Migration] Local startup migration gate started.");
        if (localAdminMode) {
            System.out.println("[SakhtYar Migration] Local database-owner mode: ENABLED; runtime ACL review is bypassed for this local profile.");
        }
        System.out.println("[SakhtYar Migration] Source: " + root);
        System.out.println("[SakhtYar Migration] Runtime role: " + RUNTIME_ROLE);
        System.out.println("[SakhtYar Migration] Backup is required before live apply. Pre-release local database-owner mode skips clone rehearsal; restricted mode retains it.");

        // Do not promote a database if the actual application credential cannot log in.
        // Missing first-run policy must still reach the clone-only draft path.
        if (localAdminMode) {
            verifyDatabaseLogin(environment, runtimeUser, runtimePassword);
        } else if (Files.isRegularFile(root.resolve("scripts/database/runtime_privileges.reviewed.json"))
                && RUNTIME_ROLE.equals(runtimeUser) && !runtimePassword.isBlank()) {
            verifyDatabaseLogin(environment, runtimeUser, runtimePassword);
        }
        long started = System.nanoTime();
        String outcome = "VERIFIED";
        try {
            Process process = builder.start();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    System.out.println(line);
                    if (line.startsWith("[Migration] startup_migration: NOOP")) outcome = "NOOP";
                    if (line.startsWith("[Migration] live_apply: PASS")) outcome = "APPLIED";
                }
            }
            // Do not forcibly terminate Flyway while it may be applying a transactional/non-transactional
            // migration. Each Docker/Git/SQL operation already has a bounded timeout in migration_lifecycle.py.
            int exitCode = process.waitFor();
            if (exitCode != 0) {
                throw new IllegalStateException(
                        "Automatic database migration was blocked (exit " + exitCode + "). "
                                + "The application will not start against an outdated or unverified schema. "
                                + "Follow the one-time runtime-policy review instructions or inspect "
                                + "the private MigrationLifecycle report."
                );
            }
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("sakhtyarMigrationEvidence", Map.of(
                    "app.local-startup.migration-outcome", outcome,
                    "app.local-startup.migration-ms", (System.nanoTime() - started) / 1_000_000L)));
            System.out.println("[SakhtYar Migration] Local database is verified and current: " + outcome);
        } catch (IOException e) {
            throw new IllegalStateException(
                    "Could not start the configured Python migration runner. "
                            + "Install Python 3.9+ or configure app.database-migration.python-executable.",
                    e
            );
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(
                    "Interrupted while waiting for the guarded database migration. "
                            + "The child operator is not forcibly terminated to avoid interrupting Flyway. "
                            + "Inspect the lifecycle lock and private report before retrying.",
                    e
            );
        }
    }

    static void verifyDatabaseLogin(Environment environment, String user, String password) {
        Properties properties = new Properties();
        properties.setProperty("user", user);
        properties.setProperty("password", password);
        properties.setProperty("connectTimeout", "5");
        properties.setProperty("socketTimeout", "10");
        try (var connection = DriverManager.getConnection(environment.getRequiredProperty("spring.datasource.url"), properties)) {
            connection.setReadOnly(true);
            try (var statement = connection.prepareStatement("SELECT current_user, session_user, current_database(), has_table_privilege(current_user,'public.flyway_schema_history','SELECT')")) {
                statement.setQueryTimeout(5);
                try (var rs = statement.executeQuery()) {
                    if (!rs.next() || !user.equals(rs.getString(1)) || !user.equals(rs.getString(2))
                            || !"sakhtyar".equals(rs.getString(3)) || !rs.getBoolean(4)) {
                        throw new IllegalStateException("Local JDBC identity/history privilege check failed before migration.");
                    }
                }
            }
            System.out.println("[SakhtYar Migration] Actual local JDBC login: PASS (read-only)");
        } catch (SQLException ex) {
            throw new IllegalStateException("Runtime JDBC login failed before migration (SQLSTATE=" + ex.getSQLState() + "). Check private runtime credentials.");
        }
    }

    static Path findProjectRoot(Path workingDirectory) {
        Path current = workingDirectory.toAbsolutePath().normalize();
        for (int depth = 0; depth < 12 && current != null; depth++) {
            if (Files.isRegularFile(current.resolve(MIGRATION_RUNNER))
                    && Files.isRegularFile(current.resolve(COMPOSE_FILE))
                    && Files.exists(current.resolve(".git"))) {
                return current;
            }
            current = current.getParent();
        }
        throw new IllegalStateException(
                "Could not find the SakhtYar repository root from the IntelliJ working directory."
        );
    }
}
