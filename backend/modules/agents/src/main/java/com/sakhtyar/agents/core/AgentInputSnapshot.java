package com.sakhtyar.agents.core;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.util.*;

/** Bounded defensive copy of the JSON-compatible legacy request graph, not an XML or ACL validator. */
public final class AgentInputSnapshot {
    private static final int MAX_CHARS=262144, MAX_NODES=8192, MAX_DEPTH=16;
    private int chars, nodes;
    private final Set<Object> active=Collections.newSetFromMap(new IdentityHashMap<>());
    private AgentInputSnapshot() {}
    public static AgentRequest copy(AgentRequest request) {
        Objects.requireNonNull(request);
        return new AgentRequest(request.requestId(),request.conversationId(),request.caseId(),request.message(),freezeParameters(request.message(),request.parameters()));
    }
    public static Map<String,Object> freezeParameters(String message,Map<String,Object> parameters){
        var snapshot=new AgentInputSnapshot();snapshot.text(message==null?"":message);
        @SuppressWarnings("unchecked")
        Map<String,Object> copy=(Map<String,Object>)snapshot.value(parameters==null?Map.of():parameters,0);
        return copy;
    }
    private void text(String s) { if(s.length()>MAX_CHARS-chars)throw invalid();chars+=s.length(); }
    private Object value(Object v,int depth) {
        if(++nodes>MAX_NODES||depth>MAX_DEPTH)throw invalid();
        if(v==null||v instanceof Boolean||v instanceof UUID||v instanceof Instant)return v;
        if(v instanceof String s){text(s);return s;}
        if(v instanceof BigDecimal d){if(d.precision()>128||Math.abs((long)d.scale())>128)throw invalid();return d;}
        if(v instanceof BigInteger i){if(i.bitLength()>512)throw invalid();return i;}
        if(v instanceof Byte||v instanceof Short||v instanceof Integer||v instanceof Long)return v;
        if(v instanceof Double d){if(!Double.isFinite(d))throw invalid();return d;}
        if(v instanceof Float f){if(!Float.isFinite(f))throw invalid();return f;}
        if(!active.add(v))throw invalid();
        try {
            if(v instanceof Map<?,?> m){
                if(m.size()>1024)throw invalid();var copy=new LinkedHashMap<String,Object>();
                for(var entry:m.entrySet()){
                    if(!(entry.getKey() instanceof String key)||key.isBlank()||key.length()>256)throw invalid();
                    text(key);copy.put(key,value(entry.getValue(),depth+1));
                }
                return Collections.unmodifiableMap(copy);
            }
            if(v instanceof List<?> list){
                if(list.size()>1024)throw invalid();var copy=new ArrayList<Object>(list.size());
                for(Object item:list)copy.add(value(item,depth+1));return Collections.unmodifiableList(copy);
            }
            throw invalid();
        }finally{active.remove(v);}
    }
    private static IllegalArgumentException invalid(){return new IllegalArgumentException("AGENT_INPUT_INVALID_OR_LIMIT");}
}
