package com.sakhtyar.aiinteractionhistory;

import java.text.Normalizer;
import java.util.*;
import java.util.regex.Pattern;

/** Bounded, deterministic, best-effort sanitization, not a PII guarantee. */
public final class SensitiveDataRedactor {
    private static final int MAX_TEXT = 8000, MAX_INPUT = 64000, MAX_DEPTH = 8, MAX_NODES = 512;
    private static final Pattern EMAIL = Pattern.compile("(?i)[A-Z0-9._%+-]+@[A-Z0-9.-]+\\.[A-Z]{2,}");
    private static final Pattern BEARER = Pattern.compile("(?i)\\bBearer\\s+[^\\s,;\\\"']+");
    private static final Pattern SECRET = Pattern.compile("(?iu)(?:api[ _-]?key|access[ _-]?token|refresh[ _-]?token|password|passwd|secret|authorization|cookie|credential|private[ _-]?key|chain[ _-]?of[ _-]?thought|reasoning[ _-]?content|رمز\\s*عبور|کلید\\s*خصوصی|توکن)\\s*[\\\"']?\\s*[:=]\\s*.*", Pattern.DOTALL);
    private static final Pattern PRIVATE = Pattern.compile("(?is)-----BEGIN[^\\r\\n]*PRIVATE KEY-----.*");
    private static final Pattern PHONE = Pattern.compile("(?<!\\d)(?:(?:\\+|00)98[ -]?|0)?9(?:[ -]?\\d){9}(?!\\d)");
    private static final Pattern CARD = Pattern.compile("(?<!\\d)(?:\\d[ -]?){15}\\d(?!\\d)");
    private static final Pattern ID = Pattern.compile("(?<!\\d)(?:\\d[ -]?){9}\\d(?!\\d)");
    private static final Pattern IBAN = Pattern.compile("(?i)\\b[A-Z]{2}\\d{2}(?:[ -]?[A-Z0-9]){11,30}\\b");
    private static final Pattern KEY = Pattern.compile("[A-Za-z_][A-Za-z0-9_-]{0,63}");
    private static final List<String> SENSITIVE = List.of("password","passwd","secret","token","authorization","apikey","accesskey","privatekey","credential","cookie","session","chainofthought","reasoning","nationalid","ssn","iban","cardnumber","phone","mobile","email","address","fullname","username","headers");

    private static String normalize(String value) {
        String s = Normalizer.normalize(value, Normalizer.Form.NFKC);
        StringBuilder out = new StringBuilder(s.length());
        s.codePoints().forEach(cp -> {
            if (Character.getType(cp) == Character.FORMAT) return;
            int digit = Character.digit(cp, 10);
            if (digit >= 0) out.append((char)('0'+digit)); else out.appendCodePoint(cp);
        });
        return out.toString();
    }
    public String redactText(String input) {
        if (input == null || input.isEmpty()) return "";
        if (input.length() > MAX_INPUT) return "[OMITTED_OVERSIZE]";
        String value = normalize(input);
        value = PRIVATE.matcher(value).replaceAll("[REDACTED_SECRET]");
        value = BEARER.matcher(value).replaceAll("[REDACTED_SECRET]");
        value = SECRET.matcher(value).replaceAll("[REDACTED_SECRET]");
        value = EMAIL.matcher(value).replaceAll("[REDACTED_EMAIL]");
        value = IBAN.matcher(value).replaceAll("[REDACTED_IBAN]");
        value = PHONE.matcher(value).replaceAll("[REDACTED_PHONE]");
        value = CARD.matcher(value).replaceAll("[REDACTED_CARD]");
        value = ID.matcher(value).replaceAll("[REDACTED_ID]");
        if (value.length() > MAX_TEXT) {
            int end=MAX_TEXT;
            if (Character.isHighSurrogate(value.charAt(end-1))) end--;
            value=value.substring(0,end)+"…[TRUNCATED]";
        }
        return value;
    }
    public Map<String,Object> redactMap(Map<String,?> input) {
        if (input == null || input.isEmpty()) return Map.of();
        return map(input,0,new Budget(),new IdentityHashMap<>());
    }
    private static final class Budget { int remaining=MAX_NODES; boolean take(){return remaining-- > 0;} }
    private Map<String,Object> map(Map<?,?> input,int depth,Budget budget,IdentityHashMap<Object,Boolean> seen) {
        if(depth>=MAX_DEPTH || seen.put(input,true)!=null) return Map.of("_omitted",true);
        try {
            Map<String,Object> safe=new LinkedHashMap<>(); int count=0;
            for(var entry:input.entrySet()) {
                if(count++>=50 || !budget.take()){safe.put("_truncated",true);break;}
                if(!(entry.getKey() instanceof String key) || !KEY.matcher(key).matches()) continue;
                String normalized=key.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
                if(SENSITIVE.stream().anyMatch(normalized::contains)) safe.put(key,"[REDACTED]");
                else safe.put(key, value(entry.getValue(),depth+1,budget,seen));
            }
            return safe;
        } finally {seen.remove(input);}
    }
    private Object value(Object v,int depth,Budget budget,IdentityHashMap<Object,Boolean> seen) {
        if(depth>=MAX_DEPTH || !budget.take()) return "[OMITTED]";
        if(v==null || v instanceof Boolean) return v;
        if(v instanceof Byte || v instanceof Short || v instanceof Integer || v instanceof Long || v instanceof java.math.BigInteger || v instanceof java.math.BigDecimal) {
            // Numeric JSON values can be identifiers or account numbers; no generic numeric allowlist exists.
            return "[OMITTED_NUMBER]";
        }
        if(v instanceof Number) return "[OMITTED_NUMBER]";
        if(v instanceof String s) return redactText(s);
        if(v instanceof Map<?,?> m) return map(m,depth,budget,seen);
        if(v instanceof List<?> list) {
            if(seen.put(list,true)!=null) return "[OMITTED_CYCLE]";
            try {
                List<Object> out=new ArrayList<>();
                for(int i=0;i<Math.min(100,list.size()) && budget.remaining>0;i++) out.add(value(list.get(i),depth+1,budget,seen));
                return out;
            } finally {seen.remove(list);}
        }
        return "[OMITTED]";
    }
}
