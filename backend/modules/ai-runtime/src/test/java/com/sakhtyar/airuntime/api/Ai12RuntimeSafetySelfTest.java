package com.sakhtyar.airuntime.api;
import java.math.*;
import java.util.*;

/** Actual dependency-free unit checks; all data synthetic. */
public final class Ai12RuntimeSafetySelfTest {
    private static int passed;
    private static void ok(boolean b){if(!b)throw new AssertionError("condition");}
    private static void deny(Runnable r){try{r.run();}catch(ChatFailure e){ok(!e.getMessage().contains("synthetic-secret"));return;}throw new AssertionError("expected rejection");}
    private static void test(String n,Runnable r){r.run();passed++;System.out.println("[PASS] "+n);}
    public static void main(String[] args){passed=0;
        test("stop unset",()->ok(!RuntimeSafety.stopRequested(null,null)));
        test("stop property",()->ok(RuntimeSafety.stopRequested("true","false")));
        test("stop environment cannot be overridden",()->ok(RuntimeSafety.stopRequested("false","true")));
        test("malformed stop denies",()->ok(RuntimeSafety.stopRequested("yes",null)&&RuntimeSafety.stopRequested(null,"")));
        test("dynamic kill switch",()->{String old=System.getProperty(RuntimeSafety.STOP_PROPERTY);try{System.setProperty(RuntimeSafety.STOP_PROPERTY,"true");deny(RuntimeSafety::requireRunning);}finally{if(old==null)System.clearProperty(RuntimeSafety.STOP_PROPERTY);else System.setProperty(RuntimeSafety.STOP_PROPERTY,old);}});
        test("cancel",()->{Thread.currentThread().interrupt();try{deny(RuntimeSafety::requireRunning);}finally{Thread.interrupted();}});
        test("Persian and ZWNJ",()->ModelPayloadGuard.result("پاسخ ساخت‌یار",Map.of("area",new BigDecimal("125.50"),"text","ساخت‌یار")));
        test("valid nested values",()->ModelPayloadGuard.result("ok",Map.of("facts",List.of(Map.of("a",1),true,1.25))));
        test("null values in map",()->{Map<String,Object> m=new HashMap<>();m.put("unknown",null);ModelPayloadGuard.result("ok",m);});
        test("oversized text",()->deny(()->ModelPayloadGuard.text("x".repeat(65_537))));
        test("blank result",()->deny(()->ModelPayloadGuard.text(" ")));
        test("raw active markup",()->deny(()->ModelPayloadGuard.text("<ScRiPt>synthetic</ScRiPt>")));
        test("script URI",()->deny(()->ModelPayloadGuard.result("ok",Map.of("link","javascript:synthetic"))));
        test("HTML data URI",()->deny(()->ModelPayloadGuard.text("data:text/html,synthetic")));
        test("credential pattern",()->deny(()->ModelPayloadGuard.text("Bearer "+"a".repeat(32))));
        test("credential key",()->deny(()->ModelPayloadGuard.result("ok",Map.of("api_key","synthetic-secret"))));
        test("tool command shape",()->deny(()->ModelPayloadGuard.result("ok",Map.of("facts",List.of(Map.of("tool_calls",List.of()))))));
        test("NUL",()->deny(()->ModelPayloadGuard.text("a\u0000b")));
        test("bidi override",()->deny(()->ModelPayloadGuard.text("a\u202eb")));
        test("unpaired surrogate",()->deny(()->ModelPayloadGuard.text("a\ud800")));
        test("valid emoji",()->ModelPayloadGuard.text("سلام 😀"));
        test("non-finite number",()->deny(()->ModelPayloadGuard.result("ok",Map.of("n",Double.NaN))));
        test("excessive decimal exponent",()->deny(()->ModelPayloadGuard.result("ok",Map.of("n",new BigDecimal("1e9999")))));
        test("non-JSON object",()->deny(()->ModelPayloadGuard.result("ok",Map.of("n",new Object()))));
        test("non-string key",()->deny(()->ModelPayloadGuard.result("ok",Map.of(3,"bad"))));
        test("cyclic map",()->{Map<String,Object> m=new HashMap<>();m.put("cycle",m);deny(()->ModelPayloadGuard.result("ok",m));});
        test("large array",()->deny(()->ModelPayloadGuard.result("ok",Map.of("rows",Collections.nCopies(513,1)))));
        test("depth limit",()->{Object v=1;for(int i=0;i<20;i++)v=List.of(v);Object deep=v;deny(()->ModelPayloadGuard.result("ok",Map.of("deep",deep)));});
        test("aggregate string limit",()->deny(()->ModelPayloadGuard.result("ok",Map.of("a",List.of("x".repeat(32000),"y".repeat(32000),"z".repeat(2000))))));
        test("JSON brackets inside strings",()->ModelPayloadGuard.jsonText("{\"a\":\"[\\\"{\"}"));
        test("JSON preparse deep",()->deny(()->ModelPayloadGuard.jsonText("[".repeat(17)+"0"+"]".repeat(17))));
        test("JSON preparse unclosed",()->deny(()->ModelPayloadGuard.jsonText("{\"a\":\"b")));
        System.out.println("AI12_RUNTIME_CORE passed="+passed);ok(passed==32);
    }
}
