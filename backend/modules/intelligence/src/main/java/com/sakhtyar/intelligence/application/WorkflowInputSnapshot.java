package com.sakhtyar.intelligence.application;
import java.math.*;
import java.time.Instant;
import java.util.*;

/** Defensive bounded immutable JSON-compatible configuration; no caller-owned mutable graph crosses a worker boundary. */
final class WorkflowInputSnapshot {
    private int nodes,chars;
    private final Set<Object> active=Collections.newSetFromMap(new IdentityHashMap<>());
    @SuppressWarnings("unchecked")
    static Map<String,Object> copy(Map<String,Object> input){return (Map<String,Object>)new WorkflowInputSnapshot().value(input==null?Map.of():input,0);}
    private void text(String s){if(s.length()>262144-chars)throw invalid();chars+=s.length();}
    private Object value(Object v,int depth){
        if(++nodes>8192||depth>16)throw invalid();
        if(v==null||v instanceof Boolean||v instanceof UUID||v instanceof Instant)return v;
        if(v instanceof String s){text(s);return s;}
        if(v instanceof BigDecimal d){if(d.precision()>128||Math.abs((long)d.scale())>128)throw invalid();return d;}
        if(v instanceof BigInteger i){if(i.bitLength()>512)throw invalid();return i;}
        if(v instanceof Byte||v instanceof Short||v instanceof Integer||v instanceof Long)return v;
        if(v instanceof Double d){if(!Double.isFinite(d))throw invalid();return d;}
        if(v instanceof Float f){if(!Float.isFinite(f))throw invalid();return f;}
        if(!active.add(v))throw invalid();
        try{
            if(v instanceof Map<?,?> m){
                if(m.size()>1024)throw invalid();var result=new LinkedHashMap<String,Object>();
                for(var e:m.entrySet()){
                    if(!(e.getKey() instanceof String k)||k.isBlank()||k.length()>256)throw invalid();
                    text(k);result.put(k,value(e.getValue(),depth+1));
                }
                return Collections.unmodifiableMap(result);
            }
            if(v instanceof List<?> a){
                if(a.size()>1024)throw invalid();var result=new ArrayList<Object>();
                for(Object x:a)result.add(value(x,depth+1));return Collections.unmodifiableList(result);
            }
            throw invalid();
        }finally{active.remove(v);}
    }
    private static IllegalArgumentException invalid(){return new IllegalArgumentException("WORKFLOW_CONFIG_INVALID_OR_LIMIT");}
}
