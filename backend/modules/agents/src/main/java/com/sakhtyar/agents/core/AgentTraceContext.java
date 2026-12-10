package com.sakhtyar.agents.core;

import java.util.Objects;
import java.util.UUID;

/** Internal synchronous diagnostic correlation, never an ACL or an HTTP header value. */
public final class AgentTraceContext {
    private static final ThreadLocal<Frame> CURRENT = new ThreadLocal<>();
    private AgentTraceContext() {}
    record Frame(UUID correlation, UUID invocation, UUID parent) {}
    static Scope open(UUID correlation) {
        Objects.requireNonNull(correlation);
        Frame previous=CURRENT.get();
        Frame next=new Frame(correlation,UUID.randomUUID(),
                previous!=null&&correlation.equals(previous.correlation())?previous.invocation():null);
        CURRENT.set(next);
        return new Scope(previous,next);
    }
    /** Starts a new server-owned request correlation, with no caller-supplied identifier. */
    public static Scope openRequest(){
        Frame previous=CURRENT.get();
        Frame next=new Frame(UUID.randomUUID(),null,null);
        CURRENT.set(next);return new Scope(previous,next);
    }
    static Frame current() { return CURRENT.get(); }
    static UUID newExecutionCorrelation(){
        Frame frame=CURRENT.get();
        return frame!=null&&frame.invocation()==null?frame.correlation():UUID.randomUUID();
    }
    /** Direct management invocations get independent server-generated IDs. */
    public static UUID correlationOrNew() {
        Frame frame=CURRENT.get();
        return frame==null?UUID.randomUUID():frame.correlation();
    }
    public static final class Scope implements AutoCloseable {
        private final Thread owner=Thread.currentThread();
        private final Frame previous, current;
        private boolean closed;
        private Scope(Frame previous,Frame current){this.previous=previous;this.current=current;}
        @Override public void close(){
            if(Thread.currentThread()!=owner)throw new IllegalStateException("AGENT_TRACE_THREAD_MISMATCH");
            if(closed)return;
            if(CURRENT.get()!=current)throw new IllegalStateException("AGENT_TRACE_ORDER_MISMATCH");
            if(previous==null)CURRENT.remove();else CURRENT.set(previous);
            closed=true;
        }
    }
}
