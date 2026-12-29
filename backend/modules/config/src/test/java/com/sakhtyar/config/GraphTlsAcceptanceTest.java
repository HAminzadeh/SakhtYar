package com.sakhtyar.config;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Assumptions;
import org.neo4j.driver.Config;

import javax.net.ssl.*;
import java.net.Socket;
import java.nio.file.*;
import java.security.KeyStore;
import java.security.cert.CertificateFactory;
import java.security.cert.CertificateException;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** Explicitly enabled against a disposable loopback fixture only. */
class GraphTlsAcceptanceTest {
    private Path cert, wrongCert;
    private GraphConnectivity.Credentials credentials;
    private int port;

    @BeforeEach
    void configure() throws Exception {
        Assumptions.assumeTrue("true".equals(System.getenv("UKG02_ISOLATED_JAVA_TEST")));
        port = Integer.parseInt(System.getenv("UKG02_FIXTURE_PORT"));
        assertTrue(port > 1024 && port != 17687 && port <= 65535);
        cert = Path.of(System.getenv("UKG02_FIXTURE_CERT"));
        wrongCert = Path.of(System.getenv("UKG02_FIXTURE_WRONG_CERT"));
        credentials = GraphConnectivity.readCredentials(Path.of(System.getenv("UKG02_FIXTURE_AUTH")));
        assertFalse(Files.isSameFile(cert, wrongCert));
    }

    private int driverQuery(Path trust) {
        Config config = GraphConnectivity.connectionConfig(
                Config.TrustStrategy.trustCustomCertificateSignedBy(trust.toFile()), true);
        return GraphConnectivity.readOnlyReady("bolt://127.0.0.1:" + port, credentials, config);
    }

    private static boolean certificateFailure(Throwable error) {
        Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        Deque<Throwable> pending = new ArrayDeque<>();
        pending.add(error);
        while (!pending.isEmpty()) {
            Throwable current = pending.remove();
            if (!visited.add(current)) continue;
            if (current instanceof SSLHandshakeException || current instanceof CertificateException) return true;
            if (current.getCause() != null) pending.add(current.getCause());
            Collections.addAll(pending, current.getSuppressed());
        }
        return false;
    }

    @Test
    void trustedDriverReadOnlyQuery() {
        assertEquals(1, driverQuery(cert));
    }

    @Test
    void driverRejectsUntrustedCertificate() {
        assertEquals(1, driverQuery(cert));
        Exception failure = assertThrows(Exception.class, () -> driverQuery(wrongCert));
        assertTrue(certificateFailure(failure), "Expected a certificate/TLS handshake failure, not a generic outage");
        assertEquals(1, driverQuery(cert));
    }

    private void hostnameHandshake(String name) throws Exception {
        KeyStore trust = KeyStore.getInstance(KeyStore.getDefaultType());
        trust.load(null, null);
        try (var in = Files.newInputStream(cert)) {
            trust.setCertificateEntry("fixture", CertificateFactory.getInstance("X.509").generateCertificate(in));
        }
        TrustManagerFactory tm = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        tm.init(trust);
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(null, tm.getTrustManagers(), null);
        try (Socket tcp = new Socket()) {
            tcp.connect(new java.net.InetSocketAddress("127.0.0.1", port), 3000);
            tcp.setSoTimeout(5000);
            try (SSLSocket tls = (SSLSocket) context.getSocketFactory().createSocket(tcp, name, port, true)) {
                SSLParameters params = tls.getSSLParameters();
                params.setEndpointIdentificationAlgorithm("HTTPS");
                tls.setSSLParameters(params);
                tls.startHandshake();
            }
        }
    }

    @Test
    void samePeerRejectsWrongHostname() throws Exception {
        hostnameHandshake("127.0.0.1");
        assertThrows(SSLHandshakeException.class, () -> hostnameHandshake("ukg02-mismatch.invalid"));
        hostnameHandshake("127.0.0.1");
        assertEquals(1, driverQuery(cert));
    }
}
