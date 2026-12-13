package com.sakhtyar.agents.toolcalling;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;

/** Only reviewed scalar values and anonymous allocations may leave the service boundary. */
public final class ToolOutput {
    private ToolOutput(){}
    public record Allocation(String participantType,BigDecimal valueSharePercent,BigDecimal costSharePercent,
            BigDecimal allocatedRevenue,BigDecimal allocatedCost,BigDecimal projectedNetValue){}
    static Map<String,Object> validate(ToolSpec spec,Map<String,Object> raw){
        if(raw==null||raw.size()>spec.schema().size()||!spec.schema().keySet().containsAll(raw.keySet()))throw rejected();
        var safe=new LinkedHashMap<String,Object>();
        for(var field:spec.schema().entrySet()){
            Object v=raw.get(field.getKey());if(v==null)continue;
            Object result=switch(field.getValue()){
                case DECIMAL -> decimal(v);
                case CODE -> code(v,"[A-Za-z0-9][A-Za-z0-9_.-]{0,63}");
                case CURRENCY -> code(v,"[A-Z]{3,8}");
                case ID -> {if(!(v instanceof UUID))throw rejected();yield v;}
                case TIME -> {if(!(v instanceof Instant))throw rejected();yield v;}
                case BOOLEAN -> {if(!(v instanceof Boolean))throw rejected();yield v;}
                case ALLOCATIONS -> allocations(v);
                case IDS -> ids(v);
            };
            safe.put(field.getKey(),result);
        }
        return Collections.unmodifiableMap(safe);
    }
    static BigDecimal decimal(Object value){
        BigDecimal n;
        if(value instanceof BigDecimal d)n=d;
        else if(value instanceof Integer||value instanceof Long||value instanceof Short||value instanceof Byte)n=new BigDecimal(value.toString());
        else throw rejected();
        if(n.precision()>40||n.scale()>18||n.scale()< -18)throw rejected();
        return n;
    }
    private static String code(Object v,String pattern){if(!(v instanceof String s)||!s.matches(pattern))throw rejected();return s;}
    private static List<Allocation> allocations(Object raw){
        if(!(raw instanceof List<?> list)||list.size()>32)throw rejected();
        var out=new ArrayList<Allocation>();
        for(Object item:list){
            if(!(item instanceof Allocation a))throw rejected();
            code(a.participantType(),"[A-Z][A-Z_]{0,31}");
            percent(a.valueSharePercent());percent(a.costSharePercent());
            decimal(a.allocatedRevenue());decimal(a.allocatedCost());decimal(a.projectedNetValue());out.add(a);
        }
        return List.copyOf(out);
    }
    private static List<UUID> ids(Object raw){
        if(!(raw instanceof List<?> list)||list.size()>64)throw rejected();
        var out=new ArrayList<UUID>();var seen=new HashSet<UUID>();
        for(Object item:list){if(!(item instanceof UUID id)||!seen.add(id))throw rejected();out.add(id);}
        out.sort(Comparator.comparing(UUID::toString));return List.copyOf(out);
    }
    private static void percent(BigDecimal n){if(decimal(n).signum()<0||n.compareTo(BigDecimal.valueOf(100))>0)throw rejected();}
    static IllegalArgumentException rejected(){return new IllegalArgumentException("TOOL_OUTPUT_REJECTED");}
}
