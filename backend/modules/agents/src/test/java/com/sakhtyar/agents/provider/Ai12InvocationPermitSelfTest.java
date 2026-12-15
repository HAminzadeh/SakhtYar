package com.sakhtyar.agents.provider;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import com.sakhtyar.airuntime.api.RuntimeSafety;
import com.sakhtyar.airuntime.api.ChatFailure;
public final class Ai12InvocationPermitSelfTest {
    private static int passed;
    private static void ok(boolean value){if(!value)throw new AssertionError("condition");}
    private static void deny(Runnable r){try{r.run();}catch(SecurityException|ChatFailure ex){return;}throw new AssertionError("expected deny");}
    private static void test(String n,Runnable r){r.run();passed++;System.out.println("[PASS] "+n);}
    public static void main(String[] args){passed=0;Object provider=new Object(),request=new Object();Runnable allowed=()->{};
        test("direct bypass denied",()->deny(()->ModelInvocationPermit.claim(provider,request)));
        test("unclaimed scope denied",()->ModelInvocationPermit.invoke(provider,request,allowed,()->{deny(ModelInvocationPermit::requireClaimed);return true;}));
        test("admitted one claim",()->ok(ModelInvocationPermit.invoke(provider,request,allowed,()->{ModelInvocationPermit.claim(provider,request);ModelInvocationPermit.requireClaimed();return true;})));
        test("wrong provider denied",()->ModelInvocationPermit.invoke(provider,request,allowed,()->{deny(()->ModelInvocationPermit.claim(new Object(),request));return true;}));
        test("wrong request denied",()->ModelInvocationPermit.invoke(provider,request,allowed,()->{deny(()->ModelInvocationPermit.claim(provider,new Object()));return true;}));
        test("second claim denied",()->ModelInvocationPermit.invoke(provider,request,allowed,()->{ModelInvocationPermit.claim(provider,request);deny(()->ModelInvocationPermit.claim(provider,request));return true;}));
        test("nested scope denied",()->ModelInvocationPermit.invoke(provider,request,allowed,()->{deny(()->ModelInvocationPermit.invoke(provider,request,allowed,()->true));return true;}));
        test("thread hop denied",()->ModelInvocationPermit.invoke(provider,request,allowed,()->{ModelInvocationPermit.claim(provider,request);try{CompletableFuture.runAsync(()->deny(ModelInvocationPermit::requireClaimed)).get(5,TimeUnit.SECONDS);}catch(Exception e){throw new AssertionError(e);}return true;}));
        test("permission revocation",()->{AtomicBoolean valid=new AtomicBoolean(true);deny(()->ModelInvocationPermit.invoke(provider,request,()->{if(!valid.get())throw new SecurityException();},()->{ModelInvocationPermit.claim(provider,request);valid.set(false);return true;}));});
        test("scope cleared after failure",()->{try{ModelInvocationPermit.invoke(provider,request,allowed,()->{ModelInvocationPermit.claim(provider,request);throw new IllegalStateException("synthetic");});throw new AssertionError();}catch(IllegalStateException expected){}deny(ModelInvocationPermit::requireClaimed);});
        test("scope cleared after success",()->{ModelInvocationPermit.invoke(provider,request,allowed,()->{ModelInvocationPermit.claim(provider,request);return true;});deny(ModelInvocationPermit::requireClaimed);});
        test("kill during claim",()->{String old=System.getProperty(RuntimeSafety.STOP_PROPERTY);try{deny(()->ModelInvocationPermit.invoke(provider,request,allowed,()->{ModelInvocationPermit.claim(provider,request);System.setProperty(RuntimeSafety.STOP_PROPERTY,"true");return true;}));}finally{if(old==null)System.clearProperty(RuntimeSafety.STOP_PROPERTY);else System.setProperty(RuntimeSafety.STOP_PROPERTY,old);}});
        test("single transport start",()->ModelInvocationPermit.invoke(provider,request,allowed,()->{ModelInvocationPermit.claim(provider,request);ModelInvocationPermit.beginTransport();deny(ModelInvocationPermit::beginTransport);return true;}));
        System.out.println("AI12_PERMIT_CORE passed="+passed);ok(passed==13);
    }
}
