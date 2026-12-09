package com.sakhtyar.agents.provider;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class AiRecoveryProbeTest {
    @Test void abortedRecoveryProbeDoesNotOpenFloodgate(){var t=new AtomicLong();var b=new AiCircuitGate(t::get);for(int i=0;i<3;i++)b.transientFailure("a");assertFalse(b.permits("a"));t.set(30_000_000_000L);assertTrue(b.permits("a"));assertFalse(b.permits("a"));t.set(60_000_000_000L);assertTrue(b.permits("a"));}
    @Test void successResetsClaim(){var t=new AtomicLong();var b=new AiCircuitGate(t::get);for(int i=0;i<3;i++)b.transientFailure("a");t.set(30_000_000_000L);assertTrue(b.permits("a"));b.success("a");assertTrue(b.permits("a"));}
    @Test void unrelatedModelUnaffected(){var b=new AiCircuitGate(()->0L);for(int i=0;i<3;i++)b.transientFailure("a");assertTrue(b.permits("b"));}
}
