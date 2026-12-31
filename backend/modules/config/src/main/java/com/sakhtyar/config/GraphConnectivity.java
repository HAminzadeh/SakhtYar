package com.sakhtyar.config;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import org.neo4j.driver.AccessMode;
import org.neo4j.driver.AuthTokens;
import org.neo4j.driver.Config;
import org.neo4j.driver.Driver;
import org.neo4j.driver.GraphDatabase;
import org.neo4j.driver.Session;
import org.neo4j.driver.SessionConfig;
import org.neo4j.driver.TransactionConfig;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;

/** Optional graph connectivity; local credentials are read from the ACL-protected UKG secret file. */
@Service
public class GraphConnectivity {
    private final Environment env;

    public GraphConnectivity(Environment env) {
        this.env = env;
    }

    public String status() {
        if (!env.getProperty("app.ukg.graph.enabled", Boolean.class, false)) {
            return "DISABLED";
        }
        try {
            String endpoint = env.getRequiredProperty("app.ukg.graph.uri");
            URI uri = URI.create(endpoint);
            if (!"bolt+s".equals(uri.getScheme()) || uri.getHost() == null
                    || (uri.getPath() != null && !uri.getPath().isEmpty() && !"/".equals(uri.getPath()))
                    || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null) {
                return "INVALID_CONFIGURATION";
            }

            Credentials credentials;
            Config.TrustStrategy trust;
            String authFile = env.getProperty("app.ukg.graph.auth-file", "").trim();
            String certificate = env.getProperty("app.ukg.graph.trust-certificate", "").trim();
            if (!authFile.isEmpty()) {
                if (!"127.0.0.1".equals(uri.getHost()) || uri.getPort() != 17687
                        || certificate.isEmpty()) {
                    return "INVALID_CONFIGURATION";
                }
                credentials = readCredentials(Path.of(authFile));
                Path certPath = Path.of(certificate).toAbsolutePath().normalize();
                if (Files.isSymbolicLink(certPath)
                        || !Files.isRegularFile(certPath, LinkOption.NOFOLLOW_LINKS)
                        || Files.size(certPath) == 0) {
                    return "INVALID_CONFIGURATION";
                }
                trust = Config.TrustStrategy.trustCustomCertificateSignedBy(certPath.toFile());
            } else {
                credentials = new Credentials(
                        env.getRequiredProperty("app.ukg.graph.username"),
                        env.getRequiredProperty("app.ukg.graph.password"));
                trust = Config.TrustStrategy.trustSystemCertificates();
            }

            String driverEndpoint = endpoint;
            if (!authFile.isEmpty()) {
                // Explicit TLS with private CA and hostname verification.
                driverEndpoint = "bolt://127.0.0.1:17687";
            }
            Config config = connectionConfig(trust, !authFile.isEmpty());

            return readOnlyReady(driverEndpoint, credentials, config) == 1 ? "OK" : "UNAVAILABLE";
        } catch (IllegalArgumentException ex) {
            logFailure(ex);
            return "INVALID_CONFIGURATION";
        } catch (Exception ex) {
            logFailure(ex);
            return "UNAVAILABLE";
        }
    }

    /**
     * Dedicated local engineering-draft connection. Reuses the existing TLS and secret
     * boundary; does not enable writes on general, production, or remote graph endpoints.
     * Caller owns the driver. No connection or schema mutation is performed here.
     */
    public Driver openLocalEngineeringDraftDriver() throws IOException {
        if (!env.acceptsProfiles(org.springframework.core.env.Profiles.of(
                "(local | development | dev) & !production & !prod & !server & !test"))
                || !env.getProperty("app.ukg.graph.enabled", Boolean.class, false)
                || !env.getProperty("app.ukg.auto03.enabled", Boolean.class, false)) {
            throw new IllegalStateException("ENGINEERING_DRAFT_DISABLED");
        }
        URI uri = URI.create(env.getRequiredProperty("app.ukg.graph.uri"));
        if (!"bolt+s".equals(uri.getScheme()) || !"127.0.0.1".equals(uri.getHost())
                || uri.getPort() != 17687 || uri.getUserInfo() != null
                || uri.getQuery() != null || uri.getFragment() != null
                || (uri.getPath() != null && !uri.getPath().isEmpty() && !"/".equals(uri.getPath()))) {
            throw new IllegalArgumentException("ENGINEERING_DRAFT_ENDPOINT");
        }
        Credentials credentials = readCredentials(Path.of(env.getRequiredProperty("app.ukg.graph.auth-file")));
        Path cert = Path.of(env.getRequiredProperty("app.ukg.graph.trust-certificate")).toAbsolutePath().normalize();
        if (Files.isSymbolicLink(cert) || !Files.isRegularFile(cert, LinkOption.NOFOLLOW_LINKS)
                || Files.size(cert) == 0) throw new IllegalArgumentException("ENGINEERING_DRAFT_CERT");
        Config config = connectionConfig(Config.TrustStrategy.trustCustomCertificateSignedBy(cert.toFile()), true);
        return GraphDatabase.driver("bolt://127.0.0.1:17687",
                AuthTokens.basic(credentials.username(), credentials.password()), config);
    }

    static Config connectionConfig(Config.TrustStrategy trust, boolean explicitTls) {
        var builder = Config.builder()
                .withConnectionTimeout(3, TimeUnit.SECONDS)
                .withConnectionAcquisitionTimeout(4, TimeUnit.SECONDS)
                .withMaxConnectionPoolSize(2)
                .withMaxTransactionRetryTime(0, TimeUnit.SECONDS);
        if (explicitTls) {
            builder.withEncryption().withTrustStrategy(trust.withHostnameVerification());
        }
        return builder.build();
    }

    static int readOnlyReady(String endpoint, Credentials credentials, Config config) {
        try (Driver driver = GraphDatabase.driver(
                endpoint, AuthTokens.basic(credentials.username(), credentials.password()), config);
             Session session = driver.session(
                     SessionConfig.builder().withDefaultAccessMode(AccessMode.READ).build())) {
            return session.run("RETURN 1 AS ready",
                    TransactionConfig.builder().withTimeout(Duration.ofSeconds(3)).build())
                    .single().get("ready").asInt();
        }
    }

    private static void logFailure(Throwable error) {
        StringBuilder types = new StringBuilder();
        Throwable current = error;

        for (int i = 0; current != null && i < 8; i++) {
            if (i > 0) types.append(" -> ");
            types.append(current.getClass().getName());
            current = current.getCause();
        }

        System.getLogger(GraphConnectivity.class.getName()).log(
                System.Logger.Level.WARNING,
                "Neo4j connection failed; exception types: " + types);
    }

    static Credentials readCredentials(Path configuredPath) throws IOException {
        Path path = configuredPath.toAbsolutePath().normalize();
        if (Files.isSymbolicLink(path)
                || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)
                || Files.size(path) < 20 || Files.size(path) > 4096) {
            throw new IllegalArgumentException("Unsafe graph credential file");
        }
        try {
            Set<java.nio.file.attribute.PosixFilePermission> permissions =
                    Files.getPosixFilePermissions(path, LinkOption.NOFOLLOW_LINKS);
            if (permissions.contains(java.nio.file.attribute.PosixFilePermission.GROUP_READ)
                    || permissions.contains(java.nio.file.attribute.PosixFilePermission.GROUP_WRITE)
                    || permissions.contains(java.nio.file.attribute.PosixFilePermission.OTHERS_READ)
                    || permissions.contains(java.nio.file.attribute.PosixFilePermission.OTHERS_WRITE)) {
                throw new IllegalArgumentException("Graph credential permissions are too broad");
            }
        } catch (UnsupportedOperationException ignored) {
            // Windows ACL is established and verified by the UKG bootstrapper.
        }

        String value = Files.readString(path).strip();
        int separator = value.indexOf('/');
        if (separator <= 0 || separator == value.length() - 1
                || value.indexOf('/', separator + 1) >= 0
                || value.chars().anyMatch(Character::isWhitespace)) {
            throw new IllegalArgumentException("Malformed graph credential file");
        }
        String username = value.substring(0, separator);
        String password = value.substring(separator + 1);
        if (!"neo4j".equals(username) || password.length() < 16) {
            throw new IllegalArgumentException("Unexpected graph credential format");
        }
        return new Credentials(username, password);
    }

    record Credentials(String username, String password) {
        @Override
        public String toString() {
            return "Credentials[username=" + username + ", password=<redacted>]";
        }
    }
}
