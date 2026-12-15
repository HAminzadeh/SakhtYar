package com.sakhtyar.airuntime.api;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.*;
import java.util.regex.Pattern;

/** Reject obvious active-content/secret markers and bound untrusted model results.
 * Not a PII classifier, a schema validator, a semantic injection detector or an ACL.
 * Never return matched values in diagnostics. Domain-specific schema and evidence checks still apply.
 */
public final class ModelPayloadGuard {
    private ModelPayloadGuard() {}
    public static final int MAX_TEXT_CHARS=65_536;
    private static final int MAX_DEPTH=16,MAX_NODES=4096,MAX_CONTAINER=512,MAX_KEY=128,MAX_VALUE=32_768;
    private static final Pattern ACTIVE=Pattern.compile("(?i)<\\s*(?:script|iframe|object|embed)\\b|javascript\\s*:|vbscript\\s*:|data\\s*:\\s*text/html");
    private static final Pattern SECRET=Pattern.compile("(?i)-----BEGIN (?:[A-Z ]{0,30})PRIVATE KEY-----|\\b(?:sk-(?:proj-|ant-)?[A-Za-z0-9_-]{20,}|gh[pousr]_[A-Za-z0-9_]{24,}|Bearer[ \\t]+[A-Za-z0-9._~+/-]{24,})");
    private static final Set<String> RESERVED=Set.of("toolcalls","toolcall","functioncall","functioncalls","toolexecutionrequests","systemprompt","developerprompt","apikey","accesstoken","refreshtoken","authorization","password","privatekey");
    public static void text(String text){
        if(text==null||text.isBlank())throw rejected();
        if(text.length()>MAX_TEXT_CHARS)throw new ChatFailure(ChatFailure.Code.OUTPUT_LIMIT);
        checkString(text,MAX_TEXT_CHARS);
    }
    /** Cheap pre-parse structural limit; the actual JSON parser remains authoritative. */
    public static void jsonText(String text){
        text(text);int depth=0,units=0;boolean in=false,escaped=false;
        for(int i=0;i<text.length();i++){
            char c=text.charAt(i);
            if(in){if(escaped)escaped=false;else if(c=='\\')escaped=true;else if(c=='"')in=false;continue;}
            if(c=='"'){in=true;continue;}
            if(c=='{'||c=='['){if(++depth>MAX_DEPTH)throw rejected();}
            else if(c=='}'||c==']'){if(--depth<0)throw rejected();}
            else if(c==','||c==':'){if(++units>MAX_NODES*2)throw rejected();}
        }
        if(in||escaped||depth!=0)throw rejected();
    }
    public static void result(String text,Map<?,?> structured){
        text(text);if(structured==null)throw rejected();
        new Walker().visit(structured,0);
    }
    private static void checkString(String value,int limit){
        if(value.length()>limit)throw rejected();
        for(int i=0;i<value.length();i++){
            char c=value.charAt(i);
            if(Character.isHighSurrogate(c)){if(i+1>=value.length()||!Character.isLowSurrogate(value.charAt(++i)))throw rejected();}
            else if(Character.isLowSurrogate(c)|| (Character.isISOControl(c)&&c!='\n'&&c!='\r'&&c!='\t'))throw rejected();
            // Direction overrides in model output can hide URLs/commands; Persian ZWNJ is permitted.
            if(c>=0x202a&&c<=0x202e||c>=0x2066&&c<=0x2069)throw rejected();
        }
        if(ACTIVE.matcher(value).find()||SECRET.matcher(value).find())throw rejected();
    }
    private static final class Walker {
        final Set<Object> active=Collections.newSetFromMap(new IdentityHashMap<>());int nodes;long chars;
        void visit(Object v,int depth){
            if(depth>MAX_DEPTH||++nodes>MAX_NODES)throw rejected();
            if(v==null||v instanceof Boolean)return;
            if(v instanceof String s){checkString(s,MAX_VALUE);charge(s.length());return;}
            if(v instanceof Number n){
                if(n instanceof BigDecimal d){if(d.precision()>128||Math.abs((long)d.scale())>128)throw rejected();}
                else if(n instanceof BigInteger i){if(i.bitLength()>426)throw rejected();}
                else if(n instanceof Double d){if(!Double.isFinite(d))throw rejected();}
                else if(n instanceof Float f){if(!Float.isFinite(f))throw rejected();}
                else if(!(n instanceof Byte||n instanceof Short||n instanceof Integer||n instanceof Long))throw rejected();
                return;
            }
            if(!active.add(v))throw rejected();
            try{
                if(v instanceof Map<?,?> m){
                    if(m.size()>MAX_CONTAINER)throw rejected();
                    for(var e:m.entrySet()){
                        if(!(e.getKey() instanceof String k)||k.isBlank())throw rejected();
                        checkString(k,MAX_KEY);charge(k.length());
                        String normalized=k.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]","");
                        if(RESERVED.contains(normalized))throw rejected();visit(e.getValue(),depth+1);
                    }
                }else if(v instanceof List<?> list){if(list.size()>MAX_CONTAINER)throw rejected();for(Object item:list)visit(item,depth+1);}
                else throw rejected();
            }finally{active.remove(v);}
        }
        void charge(int n){chars+=n;if(chars>MAX_TEXT_CHARS)throw rejected();}
    }
    private static ChatFailure rejected(){return new ChatFailure(ChatFailure.Code.INVALID_RESPONSE);}
}
