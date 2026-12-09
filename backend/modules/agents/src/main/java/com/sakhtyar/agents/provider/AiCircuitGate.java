package com.sakhtyar.agents.provider;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.LongSupplier;

/** Bounded, process-local breaker. Access is serialized by Gateway's no-wait bulkhead. */
final class AiCircuitGate {
    private final LongSupplier time;
    private final Map<String,State> states = new LinkedHashMap<>(16,0.75f,true);
    private record State(int failures,long openedAt) {}
    AiCircuitGate(LongSupplier time){this.time=time;}
    synchronized boolean permits(String key){
        var s=states.get(key);
        if(s==null || s.failures()<3) return true;
        long now=time.getAsLong();
        if(now-s.openedAt()<30_000_000_000L) return false;
        // Claim the recovery probe. If it aborts, cooldown still applies.
        states.put(key,new State(3,now));
        return true;
    }
    synchronized void transientFailure(String key){
        var s=states.get(key); int n=s==null?1:Math.min(3,s.failures()+1);
        states.put(key,new State(n,time.getAsLong()));
        if(states.size()>128) states.remove(states.keySet().iterator().next());
    }
    synchronized void success(String key){states.remove(key);}
}
