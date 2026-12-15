package com.sakhtyar.airuntime.mcp;

import java.time.*;
import java.util.*;
import java.util.function.LongSupplier;
import java.util.function.Function;
import static com.sakhtyar.airuntime.mcp.McpContract.*;

/** Closed local MCP client. Constructed only by reviewed server code; not an auto-registered Spring/LLM tool. */
public final class McpClient implements AutoCloseable {
    interface Wire extends AutoCloseable {
        boolean network();
        Map<?,?> exchange(Map<String,Object> request, boolean notification);
        @Override void close();
    }
    public interface Audit {void record(String event,Code failure,long durationMs);}
    public record Observation(Status status,String connector,String protocolVersion,Instant observedAt,boolean untrustedData){}
    private final McpAdmission.Guard guard;
    private final McpAdmission.Binding binding;
    private final ConnectorBudget budget;
    private final Clock clock;
    private final LongSupplier nano;
    private final Wire wire;
    private final boolean network;
    private final Audit audit;
    private final Thread owner=Thread.currentThread();
    private final long started;
    private boolean closed,initialized,invalidated;
    private int nextId=1, calls;
    private long discoveredAt;
    private boolean discovered;
    McpClient(McpAdmission.Guard guard,ConnectorBudget budget,Clock clock,LongSupplier nano,Wire wire,Audit audit){
        this.guard=Objects.requireNonNull(guard);this.budget=Objects.requireNonNull(budget);this.clock=Objects.requireNonNull(clock);this.nano=Objects.requireNonNull(nano);this.wire=Objects.requireNonNull(wire);this.audit=Objects.requireNonNull(audit);
        this.network=wire.network();this.binding=guard.current();this.started=nano.getAsLong();check();
    }
    private void check(){
        if(closed||invalidated||owner!=Thread.currentThread())throw fail(Code.DENIED);
        if(nano.getAsLong()-started>=30_000_000_000L)throw fail(Code.TIMEOUT);
        try{
            if(wire.network()!=network)throw fail(Code.DENIED);
            McpAdmission.require(binding,guard.current(),clock.instant(),network);
        }catch(Failure e){if(e.code()!=Code.CANCELLED)invalidated=true;throw e;}catch(RuntimeException e){invalidated=true;throw fail(Code.DENIED);}
    }
    private void trace(String event,Code code,long start){try{audit.record(event,code,Math.max(0,(nano.getAsLong()-start)/1_000_000));}catch(RuntimeException ex){invalidated=true;throw fail(Code.AUDIT_FAILURE);}}
    private <T> T send(Map<String,Object> req,boolean notification,Function<Map<?,?>,T> validator){
        check();long start=nano.getAsLong();trace("START",null,start);budget.begin();boolean success=false,providerFailure=false;
        try{
            check();Map<?,?> response=wire.exchange(req,notification);check();
            if(response==null)throw fail(Code.INVALID_RESPONSE);
            if(notification&&!response.isEmpty())throw fail(Code.INVALID_RESPONSE);
            T value=validator.apply(notification?response:result(response,(Integer)req.get("id")));
            check();trace("FINISH",null,start);success=true;return value;
        }catch(Failure e){providerFailure=Set.of(Code.TIMEOUT,Code.TRANSPORT,Code.OUTPUT_LIMIT,Code.INVALID_RESPONSE,Code.SCHEMA_DRIFT,Code.VERSION_MISMATCH).contains(e.code());
            if(Set.of(Code.DENIED,Code.DISABLED,Code.AUTHENTICATION,Code.INVALID_RESPONSE,Code.OUTPUT_LIMIT,Code.SCHEMA_DRIFT,Code.VERSION_MISMATCH,Code.AUDIT_FAILURE).contains(e.code()))invalidated=true;trace("FAILED",e.code(),start);throw e;}
        catch(RuntimeException e){providerFailure=true;trace("FAILED",Code.TRANSPORT,start);throw fail(Code.TRANSPORT);}
        finally{budget.finish(success,providerFailure);}
    }
    private void init(){if(initialized)return;int id=nextId++;send(initialize(id),false,r->{validateInitialize(r);return null;});send(notification(),true,r->null);initialized=true;}
    private void refresh(){init();int id=nextId++;send(request(id,"tools/list",Map.of()),false,r->{validateDiscovery(r);return null;});discoveredAt=nano.getAsLong();discovered=true;}
    public List<Descriptor> catalog(){check();if(!discovered||nano.getAsLong()-discoveredAt>=5_000_000_000L)refresh();check();return List.of(descriptor());}
    public Observation call(UUID requestedCase,String tool,Map<?,?> args){
        check();if(!binding.caseId().equals(requestedCase))throw fail(Code.DENIED);requireTool(tool,args);
        if(++calls>3)throw fail(Code.RATE_LIMIT);
        // Re-discover before each call, so cached metadata never authorizes schema drift.
        refresh();int id=nextId++;
        Status status=send(request(id,"tools/call",Map.of("name",TOOL,"arguments",Map.of())),false,McpContract::validateCall);
        check();return new Observation(status,"local-mcp",VERSION,clock.instant(),true);
    }
    @Override public void close(){if(owner!=Thread.currentThread())throw fail(Code.DENIED);if(!closed){closed=true;wire.close();}}
}
