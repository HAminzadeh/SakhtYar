package com.sakhtyar.airuntime.mcp;

import java.util.Objects;
import java.util.function.LongSupplier;
import static com.sakhtyar.airuntime.mcp.McpContract.*;

/** Per-connector per-process quota and single in-flight operation; no automatic retry. */
public final class ConnectorBudget {
    private static final long MINUTE=60_000_000_000L, COOLDOWN=30_000_000_000L;
    private final LongSupplier clock;
    private long window,openedAt;
    private int used,failures;
    private boolean open,busy;
    public ConnectorBudget(LongSupplier clock){this.clock=Objects.requireNonNull(clock);window=clock.getAsLong();}
    public synchronized void begin(){
        long now=clock.getAsLong();
        if(open){if(now-openedAt<COOLDOWN)throw fail(Code.CIRCUIT_OPEN);open=false;failures=0;}
        if(now-window>=MINUTE){window=now;used=0;}
        if(busy||used>=30)throw fail(Code.RATE_LIMIT);
        busy=true;used++;
    }
    public synchronized void finish(boolean success,boolean providerFailure){
        if(!busy)throw new IllegalStateException("CONNECTOR_LEASE_MISSING");
        busy=false;
        if(success){failures=0;return;}
        if(providerFailure&&++failures>=3){open=true;openedAt=clock.getAsLong();}
    }
    public record Health(boolean circuitOpen,boolean inFlight,int requestsInWindow,int consecutiveFailures){}
    public synchronized Health health(){return new Health(open&&clock.getAsLong()-openedAt<COOLDOWN,busy,clock.getAsLong()-window>=MINUTE?0:used,failures);}
}
