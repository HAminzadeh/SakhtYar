package com.sakhtyar.ukg.auto;

import java.util.Set;
import java.util.concurrent.Semaphore;
import java.util.function.Supplier;

/** Explicit capability matrix; global bounded admission, no caller-selected project. */
public final class EngineeringAccess {
    private EngineeringAccess(){}
    public enum Capability { READ, RETRY, DEVELOPER_CONTEXT }
    public static boolean permitted(Set<String> authorities,boolean authenticated,String scope,Capability action){
        if(!authenticated||!"local".equals(scope)||!authorities.contains("OPERATIONS_READ")||action==null)return false;
        return switch(action){
            case READ -> true;
            case RETRY -> authorities.contains("USER_MANAGE");
            case DEVELOPER_CONTEXT -> authorities.contains("AGENT_USE");
        };
    }
    public static final class Admission {
        private final Semaphore slots=new Semaphore(2);
        private long window=System.nanoTime();private int count;
        private synchronized boolean rate(){
            long now=System.nanoTime();if(now-window>=1_000_000_000L){window=now;count=0;}
            return count++<8;
        }
        public <T> T run(Supplier<T> action){
            if(!rate()||!slots.tryAcquire())throw new EngineeringReadModel.Fault("QUERY_BUSY");
            try{return action.get();}finally{slots.release();}
        }
    }
}
