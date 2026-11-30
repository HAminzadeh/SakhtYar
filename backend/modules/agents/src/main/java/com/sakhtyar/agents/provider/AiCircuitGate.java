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
        return s==null || s.failures()<3 || time.getAsLong()-s.openedAt()>=30_000_000_000L;
    }
    synchronized void transientFailure(String key){
        var s=states.get(key); int n=s==null?1:Math.min(3,s.failures()+1);
        states.put(key,new State(n,time.getAsLong()));
        if(states.size()>128) states.remove(states.keySet().iterator().next());
    }
    synchronized void success(String key){states.remove(key);}
}
