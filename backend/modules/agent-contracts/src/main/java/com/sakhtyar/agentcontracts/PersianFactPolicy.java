package com.sakhtyar.agentcontracts;

import java.math.BigDecimal;
import java.util.*;
import java.util.regex.*;

/** Inactive typed policy for numeric candidates, not a second Persian normalizer or extractor.
 * Callers must obtain domain facts through authorized server adapters; this class does not grant authority.
 */
public final class PersianFactPolicy {
    private PersianFactPolicy(){}
    public enum Field { LAND_AREA_M2, FRONTAGE_M, EXISTING_FLOORS }
    public enum Source { DOMAIN_RECORD, USER_ASSERTED, RULE_EXTRACTION, MODEL_PROPOSAL }
    public enum Unit { M2, M, COUNT }
    public record Fact(Field field,BigDecimal value,Unit unit,Source source,String reference){
        public Fact { Objects.requireNonNull(field);Objects.requireNonNull(value);Objects.requireNonNull(unit);Objects.requireNonNull(source);Objects.requireNonNull(reference);
            if(reference.isBlank()||reference.length()>256||value.signum()<0||value.precision()>30||value.scale()<0||value.scale()>10||unit!=unitFor(field)||field==Field.EXISTING_FLOORS&&(value.stripTrailingZeros().scale()>0||value.compareTo(BigDecimal.valueOf(1000000000))>0))throw bad(); }
    }
    public record Resolution(Map<Field,Fact> accepted,Set<Field> conflicts,Set<Field> missing){
        public Resolution {accepted=Map.copyOf(accepted);conflicts=Set.copyOf(conflicts);missing=Set.copyOf(missing);}
        public boolean complete(){return conflicts.isEmpty()&&missing.isEmpty();}
    }
    private static Unit unitFor(Field f){return switch(f){case LAND_AREA_M2->Unit.M2;case FRONTAGE_M->Unit.M;case EXISTING_FLOORS->Unit.COUNT;};}
    private static IllegalArgumentException bad(){return new IllegalArgumentException("PERSIAN_FACT_INVALID");}
    public static Resolution resolve(List<Fact> facts, Set<Field> required){
        if(facts==null||facts.size()>64||required==null)throw bad();var accepted=new EnumMap<Field,Fact>(Field.class);var conflicts=EnumSet.noneOf(Field.class);var missing=EnumSet.noneOf(Field.class);
        for(Field f:Field.values()){
            var group=facts.stream().filter(x->x.field()==f).toList();
            // A model proposal never supplies an authoritative numeric value, even if it is the only value.
            var trusted=group.stream().filter(x->x.source()!=Source.MODEL_PROPOSAL).sorted(Comparator.comparing(Fact::source)).toList();
            if(trusted.isEmpty()){if(required.contains(f))missing.add(f);continue;}
            var first=trusted.getFirst();if(group.stream().anyMatch(x->x.value().compareTo(first.value())!=0)){conflicts.add(f);continue;}
            accepted.put(f,first);
        }
        return new Resolution(accepted,conflicts,missing);
    }
    /** Strict deliberately restricted JSON subset: flat allowlisted nonnegative plain decimals only.
     * No strings, escaped keys, exponents, unknown fields, duplicates, nested objects or trailing tokens.
     * This is not a general JSON parser and is not wired into the existing PersianAgent.
     */
    private static final Pattern ENTRY=Pattern.compile("[ \\t\\r\\n]*\"(landAreaM2|frontageM|existingFloors)\"[ \\t\\r\\n]*:[ \\t\\r\\n]*(0|[1-9][0-9]{0,29})(\\.[0-9]{1,10})?[ \\t\\r\\n]*");
    public static List<Fact> parseNumericProposal(String json){
        if(json==null||json.length()>2048)throw bad();String s=json.replaceAll("^[ \\t\\r\\n]+|[ \\t\\r\\n]+$", "");if(!s.startsWith("{")||!s.endsWith("}"))throw bad();
        int pos=1,end=s.length()-1;var result=new ArrayList<Fact>();var seen=EnumSet.noneOf(Field.class);
        if(s.substring(pos,end).matches("[ \\t\\r\\n]*"))return List.of();
        while(pos<end){var m=ENTRY.matcher(s);m.region(pos,end);if(!m.lookingAt())throw bad();
            Field f=switch(m.group(1)){case "landAreaM2"->Field.LAND_AREA_M2;case "frontageM"->Field.FRONTAGE_M;case "existingFloors"->Field.EXISTING_FLOORS;default->throw bad();};
            if(!seen.add(f))throw bad();var v=new BigDecimal(m.group(2)+(m.group(3)==null?"":m.group(3)));result.add(new Fact(f,v,unitFor(f),Source.MODEL_PROPOSAL,"model-proposal"));
            pos=m.end();if(pos==end)break;if(s.charAt(pos++)!=','||s.substring(pos,end).matches("[ \\t\\r\\n]*"))throw bad();
        }
        return List.copyOf(result);
    }
    /** Plain deterministic Persian text. No raw markup, raw provider output or reference text. */
    public static String render(Resolution r){
        var b=new StringBuilder();for(Field f:Field.values()){
            String label=switch(f){case LAND_AREA_M2->"مساحت زمین";case FRONTAGE_M->"عرض بر";case EXISTING_FLOORS->"تعداد طبقات موجود";};
            if(r.conflicts().contains(f))b.append(label).append(": اطلاعات متعارض است؛ لطفاً مقدار را تأیید کنید.\n");
            else if(r.missing().contains(f))b.append(label).append(": اطلاعات لازم است.\n");
            else if(r.accepted().containsKey(f)){var fact=r.accepted().get(f);b.append(label).append(": ").append(fact.value().toPlainString()).append(switch(fact.unit()){case M2->" متر مربع";case M->" متر";case COUNT->" طبقه";}).append(fact.source()==Source.DOMAIN_RECORD?" (داده ثبت‌شده)":" (نیازمند تأیید)").append('\n');}
        }return b.toString();
    }
}
