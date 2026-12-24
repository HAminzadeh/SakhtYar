package com.sakhtyar.config;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import static org.junit.jupiter.api.Assertions.*;
class GraphConnectivityTest {
 @Test void disabledByDefault() { assertEquals("DISABLED", new GraphConnectivity(new MockEnvironment()).status()); }
 @Test void rejectsUntrustedTransport() { assertEquals("INVALID_CONFIGURATION", new GraphConnectivity(new MockEnvironment().withProperty("app.ukg.graph.enabled","true").withProperty("app.ukg.graph.uri","bolt+ssc://localhost:7687")).status()); }
 @Test void missingConfigurationFailsClosed() { assertEquals("UNAVAILABLE", new GraphConnectivity(new MockEnvironment().withProperty("app.ukg.graph.enabled","true")).status()); }
 @Test void liveWhenExplicitlyConfigured() {
   org.junit.jupiter.api.Assumptions.assumeTrue("true".equals(System.getenv("UKG_GRAPH_LIVE_TEST")));
   assertEquals("OK", new GraphConnectivity(new org.springframework.core.env.StandardEnvironment()).status());
 }
}
