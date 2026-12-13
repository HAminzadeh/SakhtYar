package com.sakhtyar.intelligence.application;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongSupplier;

/** Bounded, zero-queue workers. Callers must explicitly authorize read-only isolated tasks. */
final class WorkflowParallelExecutor implements AutoCloseable {
    private static final int CAPACITY=4;
    private final ThreadPoolExecutor workers;
    WorkflowParallelExecutor(){
        var sequence=new AtomicInteger();
        workers=new ThreadPoolExecutor(0,CAPACITY,30,TimeUnit.SECONDS,new SynchronousQueue<>(),r->{
            var t=new Thread(r,"sakhtyar-workflow-read-"+sequence.incrementAndGet());
            t.setDaemon(true);return t;
        },new ThreadPoolExecutor.AbortPolicy());
    }
    <T> List<T> execute(List<? extends Callable<T>> calls,LongSupplier remainingNanos){
        if(calls.isEmpty()||calls.size()>CAPACITY)throw new IllegalArgumentException("WORKFLOW_PARALLEL_WIDTH");
        List<Future<T>> futures=new ArrayList<>();
        try{
            for(var call:calls){
                if(Thread.currentThread().isInterrupted()||remainingNanos.getAsLong()<=0)throw new CancellationException("WORKFLOW_PARALLEL_DEADLINE");
                futures.add(workers.submit(call));
            }
            var values=new ArrayList<T>();
            for(var f:futures){
                long remaining=remainingNanos.getAsLong();
                if(remaining<=0)throw new CancellationException("WORKFLOW_PARALLEL_DEADLINE");
                values.add(f.get(remaining,TimeUnit.NANOSECONDS));
            }
            return List.copyOf(values);
        }catch(InterruptedException ex){Thread.currentThread().interrupt();throw new CancellationException("WORKFLOW_CANCELLED");}
        catch(TimeoutException ex){throw new CancellationException("WORKFLOW_PARALLEL_DEADLINE");}
        catch(RejectedExecutionException ex){throw new IllegalStateException("WORKFLOW_PARALLEL_CAPACITY",ex);}
        catch(ExecutionException ex){
            if(ex.getCause() instanceof RuntimeException runtime)throw runtime;
            if(ex.getCause() instanceof Error error)throw error;
            throw new IllegalStateException("WORKFLOW_PARALLEL_FAILED",ex.getCause());
        }finally{for(var f:futures)if(!f.isDone())f.cancel(true);}
    }
    @Override public void close(){workers.shutdownNow();}
}
