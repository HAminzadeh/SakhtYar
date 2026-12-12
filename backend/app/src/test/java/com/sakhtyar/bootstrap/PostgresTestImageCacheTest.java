package com.sakhtyar.bootstrap;

import org.junit.jupiter.api.Test;

class PostgresTestImageCacheTest {
    @Test void offlineFirstImageCacheContract() throws Exception {
        PostgresTestImageCacheSelfTest.main(new String[0]);
    }
}
