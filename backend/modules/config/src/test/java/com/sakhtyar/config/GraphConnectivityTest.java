package com.sakhtyar.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.env.MockEnvironment;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class GraphConnectivityTest {
    @TempDir
    Path tempDir;

    @Test
    void disabledByDefault() {
        assertEquals("DISABLED", new GraphConnectivity(new MockEnvironment()).status());
    }

    @Test
    void rejectsUntrustedTransport() {
        assertEquals("INVALID_CONFIGURATION", new GraphConnectivity(new MockEnvironment()
                .withProperty("app.ukg.graph.enabled", "true")
                .withProperty("app.ukg.graph.uri", "bolt+ssc://localhost:7687")).status());
    }

    @Test
    void missingConfigurationFailsClosed() {
        assertEquals("UNAVAILABLE", new GraphConnectivity(new MockEnvironment()
                .withProperty("app.ukg.graph.enabled", "true")).status());
    }

    @Test
    void localFileCredentialsRequireLoopbackEndpointAndCertificate() {
        MockEnvironment environment = new MockEnvironment()
                .withProperty("app.ukg.graph.enabled", "true")
                .withProperty("app.ukg.graph.uri", "bolt+s://example.org:17687")
                .withProperty("app.ukg.graph.auth-file", tempDir.resolve("knowledge.auth").toString())
                .withProperty("app.ukg.graph.trust-certificate", tempDir.resolve("public.crt").toString());
        assertEquals("INVALID_CONFIGURATION", new GraphConnectivity(environment).status());
    }

    @Test
    void readsProvisionedCredentialFileWithoutPublishingSecret() throws IOException {
        Path auth = tempDir.resolve("knowledge.auth");
        Files.writeString(auth, "neo4j/0123456789abcdef0123456789abcdef");
        restrictPermissions(auth);
        GraphConnectivity.Credentials credentials = GraphConnectivity.readCredentials(auth);
        assertEquals("neo4j", credentials.username());
        assertEquals("0123456789abcdef0123456789abcdef", credentials.password());
    }

    @Test
    void rejectsMalformedCredentialFile() throws IOException {
        Path auth = tempDir.resolve("knowledge.auth");
        Files.writeString(auth, "neo4j/short");
        restrictPermissions(auth);
        assertThrows(IllegalArgumentException.class, () -> GraphConnectivity.readCredentials(auth));
    }


    @Test
    void liveRejectsUntrustedCertificateWhenExplicitlyConfigured() {
        org.junit.jupiter.api.Assumptions.assumeTrue(
                "true".equals(System.getenv("UKG_GRAPH_NEGATIVE_TLS_TEST")));
        assertEquals("UNAVAILABLE",
                new GraphConnectivity(new org.springframework.core.env.StandardEnvironment()).status());
    }

    private static void restrictPermissions(Path file) throws IOException {
        try {
            Files.setPosixFilePermissions(file, Set.of(
                    PosixFilePermission.OWNER_READ,
                    PosixFilePermission.OWNER_WRITE
            ));
        } catch (UnsupportedOperationException ignored) {
            // Windows ACL is validated by the UKG bootstrapper.
        }
    }

    @Test
    void liveWhenExplicitlyConfigured() {
        org.junit.jupiter.api.Assumptions.assumeTrue("true".equals(System.getenv("UKG_GRAPH_LIVE_TEST")));
        assertEquals("OK", new GraphConnectivity(new org.springframework.core.env.StandardEnvironment()).status());
    }
}