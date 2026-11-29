package com.sakhtyar.bootstrap;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class LocalStartupReporterTest {
    @Test void redactsSensitiveUrlParts() {
        assertEquals("http://localhost:19000", LocalStartupReporter.safeAddress("http://user:password@localhost:19000/private?token=x#secret"));
        assertEquals("UNAVAILABLE", LocalStartupReporter.safeAddress("not-a-url"));
    }
    @Test void neverProbesRemoteEndpoint() {
        assertEquals("NOT_PROBED_NON_LOCAL", LocalStartupReporter.tcpStatus("http://example.org:8080"));
    }
}
