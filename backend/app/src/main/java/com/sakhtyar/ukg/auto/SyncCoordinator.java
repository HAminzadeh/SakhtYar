package com.sakhtyar.ukg.auto;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static com.sakhtyar.ukg.auto.DraftGraph.*;

/** Single-flight coordinator, draft-only CAS. No publication or data writes. */
public final class SyncCoordinator implements AutoCloseable {
    public enum State{IDLE,RUNNING,SUCCEEDED,FAILED,DEGRADED}
    public record Status(State state,String job,String reason,int added,int modified,int removed,boolean noOp){}
    public interface Lease extends AutoCloseable{boolean valid(); boolean authorize(String hash); default long fence(){return 0;} void close();}
    public interface LeasePort{Lease acquire(Duration ttl);}
    @FunctionalInterface public interface Loader{Snapshot load() throws Exception;}
    private final Store store;private final LeasePort leases;private final Loader loader;
    private final Duration timeout;private final java.util.function.Consumer<Status> observer;
    private final ExecutorService worker=Executors.newSingleThreadExecutor(r->{var t=new Thread(r,"ukg-auto02-worker");t.setDaemon(true);return t;});
    private final ScheduledExecutorService timer=Executors.newSingleThreadScheduledExecutor(r->{var t=new Thread(r,"ukg-auto02-timeout");t.setDaemon(true);return t;});
    private final AtomicBoolean busy=new AtomicBoolean(),closed=new AtomicBoolean();
    private final AtomicReference<Status> status=new AtomicReference<>(new Status(State.IDLE,"","NOT_STARTED",0,0,0,false));
    private final AtomicReference<Thread> active=new AtomicReference<>();
    private final Object commitGuard=new Object();
    private volatile Snapshot lastSuccessful;
    private volatile long lastDurationNanos;
    public Snapshot lastSuccessful(){return lastSuccessful;}
    public long lastDurationNanos(){return lastDurationNanos;}
    public boolean busy(){return busy.get();}
    public SyncCoordinator(Store store,LeasePort leases,Loader loader,Duration timeout){
        this(store,leases,loader,timeout,s->{});
    }
    public SyncCoordinator(Store store,LeasePort leases,Loader loader,Duration timeout,java.util.function.Consumer<Status> observer){
        this.observer=Objects.requireNonNull(observer);
        this.store=Objects.requireNonNull(store);this.leases=Objects.requireNonNull(leases);this.loader=Objects.requireNonNull(loader);
        if(timeout.toSeconds()<1||timeout.toSeconds()>600)throw new IllegalArgumentException("TIMEOUT");this.timeout=timeout;
    }
    public Status status(){return status.get();}
    public boolean submit(){
        if(closed.get()||busy.get())return false;
        synchronized(commitGuard){
            if(closed.get()||!busy.compareAndSet(false,true))return false;
            String job=UUID.randomUUID().toString();status.set(new Status(State.RUNNING,job,"STARTED",0,0,0,false));
            try{worker.execute(()->run(job));return true;}catch(RejectedExecutionException e){busy.set(false);status.set(new Status(State.DEGRADED,job,"SHUTDOWN",0,0,0,false));return false;}
        }
    }
    private void run(String job){
        var cancelled=new AtomicBoolean();active.set(Thread.currentThread());long start=System.nanoTime();
        ScheduledFuture<?> watchdog=null;String phase="LEASE";
        try{
            watchdog=timer.schedule(()->{synchronized(commitGuard){if(status.get().state==State.RUNNING&&status.get().job.equals(job)){cancelled.set(true);Thread t=active.get();if(t!=null)t.interrupt();status.set(new Status(State.DEGRADED,job,"TIMEOUT",0,0,0,false));}}},timeout.toMillis(),TimeUnit.MILLISECONDS);
            try(Lease lease=leases.acquire(timeout.plusSeconds(30))){
                if(lease==null||!lease.valid()){status.set(new Status(State.DEGRADED,job,"LEASE_UNAVAILABLE",0,0,0,false));return;}
                phase="LOAD";Snapshot next=loader.load();
                if(!lease.valid()||Thread.currentThread().isInterrupted())throw new IllegalStateException("LEASE_LOST");
                long remaining=timeout.toNanos()-(System.nanoTime()-start);
                if(remaining<=0)throw new InterruptedException();
                phase="STORE_BEGIN";store.begin(lease.fence(),Duration.ofNanos(remaining));
                try {
                    phase="STORE_READ";Snapshot old=store.current();
                    Delta delta=diff(old,next);
                    Snapshot updated=apply(old,next,delta);
                    synchronized(commitGuard){
                        if(cancelled.get()||closed.get()||Thread.currentThread().isInterrupted())throw new InterruptedException();
                        if(!lease.valid()||!lease.authorize(updated.fingerprint()))throw new IllegalStateException("LEASE_LOST");
                        boolean noOp=old!=null&&delta.empty()&&old.revision().equals(next.revision());
                        phase="STORE_WRITE";if(!store.compareAndSet(old,noOp?old:updated))throw new IllegalStateException("STORE_CONFLICT");
                        lastSuccessful=noOp?old:updated;
                        status.set(new Status(State.SUCCEEDED,job,"DRAFT_ONLY",delta.added().size(),delta.modified().size(),delta.removed().size(),noOp));
                    }
                } finally {store.end();}
            }
        }catch(Exception e){
            synchronized(commitGuard){
                if(!cancelled.get())status.set(new Status(e instanceof IllegalArgumentException?State.FAILED:State.DEGRADED,job,closed.get()?"CANCELLED":failureReason(e,phase),0,0,0,false));
            }
        }finally{
            lastDurationNanos=System.nanoTime()-start;
            if(watchdog!=null)watchdog.cancel(false);active.set(null);Thread.interrupted();try{observer.accept(status.get());}catch(RuntimeException ignored){}finally{busy.set(false);}
        }
    }
    private static String failureReason(Exception e,String phase){
        if("LOAD".equals(phase)){
            if(e instanceof java.io.IOException)return "MANIFEST_REJECTED";
            if(e instanceof java.sql.SQLException)return "CATALOG_BLOCKED";
        }
        // Never leak free-text exceptions, SQL, driver endpoints or credentials.
        String message=e.getMessage();
        if(message!=null&&Set.of("DURABLE_STORE_DISABLED","GRAPH_CONNECTION","ENGINEERING_DRAFT_DISABLED",
                "ENGINEERING_DRAFT_ENDPOINT","ENGINEERING_DRAFT_CERT","SCHEMA_REQUIRED","SCHEMA_MISMATCH",
                "SCHEMA_INDEX_REQUIRED","RETENTION_CAPACITY","STALE_FENCE","LEASE_LOST","STORE_CONFLICT",
                "VERSION_INTEGRITY","STORED_COUNT","STAGE_HASH","DEADLINE").contains(message))return message;
        return switch(phase){case "STORE_BEGIN"->"NEO4J_BEGIN_BLOCKED";case "STORE_READ"->"NEO4J_READ_BLOCKED";
            case "STORE_WRITE"->"NEO4J_WRITE_BLOCKED";case "LEASE"->"LEASE_BLOCKED";default->"SYNC_BLOCKED";};
    }
    public void close(){
        synchronized(commitGuard){closed.set(true);Thread t=active.get();if(t!=null)t.interrupt();}
        worker.shutdownNow();timer.shutdownNow();
    }
}
