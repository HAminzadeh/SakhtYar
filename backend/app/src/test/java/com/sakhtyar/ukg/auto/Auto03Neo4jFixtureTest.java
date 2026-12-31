package com.sakhtyar.ukg.auto;

import java.net.URI;
import java.util.*;
import org.neo4j.driver.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.*;

/** Explicit disposable-instance test. Never runs against ordinary local graph proxy. */
class Auto03Neo4jFixtureTest {
    @Test void isolatedPersistence(){
        assumeTrue("DISPOSABLE_EMPTY_NEO4J".equals(System.getenv("UKG_AUTO03_FIXTURE_CONFIRM")));
        String endpoint=Objects.requireNonNull(System.getenv("UKG_AUTO03_FIXTURE_URI"));
        URI uri=URI.create(endpoint);
        assertEquals("bolt",uri.getScheme());assertEquals("127.0.0.1",uri.getHost());
        assertTrue(uri.getPort()>1024&&uri.getPort()!=7687&&uri.getPort()!=17687);
        assertNull(uri.getUserInfo());assertNull(uri.getQuery());assertNull(uri.getFragment());
        assertTrue(uri.getPath().isEmpty()||uri.getPath().equals("/"));
        String user=Objects.requireNonNull(System.getenv("UKG_AUTO03_FIXTURE_USER"));
        String secret=Objects.requireNonNull(System.getenv("UKG_AUTO03_FIXTURE_PASSWORD"));
        java.util.function.Supplier<Driver> open=()->GraphDatabase.driver(endpoint,AuthTokens.basic(user,secret),
            Config.builder().withMaxTransactionRetryTime(0,java.util.concurrent.TimeUnit.SECONDS).build());
        try(var driver=open.get();var s=driver.session()){
            assertEquals(0,s.run("MATCH (n) RETURN count(n) AS count").single().get("count").asLong(),"fixture must be empty");
        }
        String scope="fixture-"+UUID.randomUUID().toString().replace("-","");
        var a=Auto03Fixture.graph("a");var b=Auto03Fixture.graph("b");
        String initial;
        try(var first=new Neo4jDraftStore(open,scope,10,true);var other=new Neo4jDraftStore(open,scope,10,false)){
            first.begin(1);assertNull(first.current());assertTrue(first.compareAndSet(null,a));first.end();
            initial=first.history(Long.MAX_VALUE,10).getFirst().id();
            first.begin(2);var old=first.current();other.begin(3);
            assertFalse(first.compareAndSet(old,b));first.end();
            assertTrue(other.compareAndSet(other.current(),b));other.end();
            var history=other.history(Long.MAX_VALUE,10);assertEquals(2,history.size());
            assertEquals(1,other.compare(initial,history.getFirst().id(),0,10).total());
            try(var isolated=new Neo4jDraftStore(open,"fixture-"+UUID.randomUUID().toString().replace("-",""),10,false)){
                assertNull(isolated.current());assertTrue(isolated.history(Long.MAX_VALUE,10).isEmpty());
            }
        }
        try(var restarted=new Neo4jDraftStore(open,scope,10,false)){
            assertEquals(b,restarted.current());
            restarted.begin(4);assertTrue(restarted.rollbackDraft(initial));restarted.end();
            assertEquals(a,restarted.current());assertEquals(2,restarted.history(Long.MAX_VALUE,10).size());
            restarted.begin(5);assertTrue(restarted.compareAndSet(a,a));restarted.end();
            assertEquals(2,restarted.history(Long.MAX_VALUE,10).size());
            try(var broken=new Neo4jDraftStore(open,scope,10,false,()->{throw new IllegalStateException("FIXTURE_CRASH");})){
                broken.begin(6);
                assertThrows(IllegalStateException.class,()->broken.compareAndSet(a,Auto03Fixture.graph("new")));
                broken.end();
            }
            assertEquals(a,restarted.current());assertEquals(2,restarted.history(Long.MAX_VALUE,10).size());
            if("YES".equals(System.getenv("UKG_AUTO03_FIXTURE_SCALE"))){
                var large=Auto03Fixture.scaleGraph();long start=System.nanoTime();
                restarted.begin(7);assertTrue(restarted.compareAndSet(a,large));restarted.end();
                assertEquals(large,restarted.current());
                System.out.printf("AUTO03_NEO4J_SCALE facts=%d edges=%d elapsedMs=%d%n",large.facts().size(),large.edges().size(),(System.nanoTime()-start)/1_000_000);
            }
        }
    }
}
