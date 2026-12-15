package com.sakhtyar.agents.provider;

import com.sakhtyar.airuntime.api.RuntimeSafety;
import java.util.Objects;
import java.util.function.Supplier;

/** Non-inheritable, single-claim scope issued only inside the provider package.
 * Protects production provider entrypoints from accidental direct calls, not arbitrary JVM code.
 * The Gateway owns authorization, route/budget admission and the request identity.
 */
public final class ModelInvocationPermit {
    private ModelInvocationPermit() {}
    private static final ThreadLocal<Scope> CURRENT=new ThreadLocal<>();
    private static final class Scope {
        final Object provider,request;final Thread owner=Thread.currentThread();final Runnable admission;
        boolean claimed,transportStarted;
        Scope(Object p,Object r,Runnable a){provider=p;request=r;admission=a;}
        void check(){if(owner!=Thread.currentThread())throw denied();RuntimeSafety.requireRunning();admission.run();}
    }
    static <T>T invoke(Object provider,Object request,Runnable admission,Supplier<T> operation){
        if(CURRENT.get()!=null)throw denied();
        Scope scope=new Scope(Objects.requireNonNull(provider),Objects.requireNonNull(request),Objects.requireNonNull(admission));
        scope.check();CURRENT.set(scope);
        try{T result=operation.get();scope.check();return result;}finally{CURRENT.remove();}
    }
    public static void claim(Object provider,Object request){
        Scope scope=CURRENT.get();
        if(scope==null||scope.claimed||scope.provider!=provider||scope.request!=request)throw denied();
        scope.check();scope.claimed=true;
    }
    public static void beginTransport(){
        requireClaimed();Scope scope=CURRENT.get();if(scope.transportStarted)throw denied();scope.transportStarted=true;
    }
    public static void requireClaimed(){
        Scope scope=CURRENT.get();if(scope==null||!scope.claimed)throw denied();scope.check();
    }
    private static SecurityException denied(){return new SecurityException("AI_GATEWAY_PERMIT_REQUIRED");}
}
