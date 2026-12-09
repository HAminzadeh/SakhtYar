package com.sakhtyar.agents.provider;

import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.function.LongSupplier;

/** Bounded jitter before an already-allowed distinct fallback, not same-model retry. */
final class AiFallbackBackoff {
    private AiFallbackBackoff() {}
    @FunctionalInterface interface Sleeper { void sleep(long millis) throws InterruptedException; }
    static long delayMillis(UUID correlation) {return 25L+Math.floorMod(Objects.requireNonNull(correlation).hashCode(),51);}
    static void pause(UUID correlation,LongSupplier remaining) {pause(correlation,remaining,Thread::sleep);}
    static void pause(UUID correlation,LongSupplier remaining,Sleeper sleeper) {
        if(Thread.currentThread().isInterrupted()) throw new CancellationException("AI_CANCELLED");
        long delay=delayMillis(correlation);
        if(remaining.getAsLong()<=delay) throw new IllegalStateException("AI_REQUEST_DEADLINE");
        try {sleeper.sleep(delay);} catch(InterruptedException ex) {
            Thread.currentThread().interrupt();throw new CancellationException("AI_CANCELLED");
        }
        if(Thread.currentThread().isInterrupted()) throw new CancellationException("AI_CANCELLED");
        if(remaining.getAsLong()<=0) throw new IllegalStateException("AI_REQUEST_DEADLINE");
    }
}
