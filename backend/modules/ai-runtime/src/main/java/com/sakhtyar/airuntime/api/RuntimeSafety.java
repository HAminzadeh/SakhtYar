package com.sakhtyar.airuntime.api;

/** Operator-controlled stop: either source may deny, neither overrides a denial.
 * No model, request DTO, session or database configuration can open external egress.
 * This is a process-local boundary, not a network firewall or a distributed switch.
 */
public final class RuntimeSafety {
    private RuntimeSafety() {}
    public static final String STOP_PROPERTY="sakhtyar.ai.emergency-stop";
    public static final String STOP_ENV="SAKHTYAR_AI_EMERGENCY_STOP";
    public static boolean stopRequested(String property,String environment){
        return denies(property)||denies(environment);
    }
    private static boolean denies(String value){return value!=null&&!"false".equalsIgnoreCase(value);}
    public static boolean stopped(){
        try{return stopRequested(System.getProperty(STOP_PROPERTY),System.getenv(STOP_ENV));}
        catch(SecurityException ex){return true;}
    }
    public static void requireRunning(){
        if(Thread.currentThread().isInterrupted())throw new ChatFailure(ChatFailure.Code.CANCELLED);
        if(stopped())throw new ChatFailure(ChatFailure.Code.POLICY_DENIED);
    }
}
