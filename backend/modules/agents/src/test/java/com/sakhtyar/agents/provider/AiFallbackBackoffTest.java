package com.sakhtyar.agents.provider;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class AiFallbackBackoffTest {
    private static final UUID ID=new UUID(0,0);
    @Test void delayIsBounded(){for(int i=0;i<1000;i++){long d=AiFallbackBackoff.delayMillis(new UUID(0,i));assertTrue(d>=25 && d<=75);}}
    @Test void delayDeterministic(){assertEquals(AiFallbackBackoff.delayMillis(ID),AiFallbackBackoff.delayMillis(ID));}
    @Test void pausesOnce(){AtomicLong delay=new AtomicLong();AiFallbackBackoff.pause(ID,()->1000,delay::set);assertEquals(25L,delay.get());}
    @Test void noSleepWithoutTime(){assertThrows(IllegalStateException.class,()->AiFallbackBackoff.pause(ID,()->25,m->{throw new AssertionError("unexpected sleep");}));}
    @Test void rechecksRemainingAfterSleep(){AtomicLong remaining=new AtomicLong(1000);assertThrows(IllegalStateException.class,()->AiFallbackBackoff.pause(ID,remaining::get,m->remaining.set(0)));}
    @Test void interruptedSleepCancels(){try{assertThrows(CancellationException.class,()->AiFallbackBackoff.pause(ID,()->1000,m->{throw new InterruptedException();}));assertTrue(Thread.currentThread().isInterrupted());}finally{Thread.interrupted();}}
    @Test void alreadyInterruptedNeverSleeps(){try{Thread.currentThread().interrupt();assertThrows(CancellationException.class,()->AiFallbackBackoff.pause(ID,()->1000,m->{throw new AssertionError("unexpected sleep");}));}finally{Thread.interrupted();}}
}
