package com.sakhtyar.agents.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Child contexts expire on return. The shared scope is confined to one authenticated execution thread. */
public final class AgentExecutionContext {
    private final AgentBus bus;
    private final AgentExecutionScope scope;
    private final List<AgentType> callChain;
    private boolean closed;
    private AgentExecutionContext(AgentBus bus,AgentExecutionScope scope,List<AgentType> callChain){
        this.bus=bus;this.scope=scope;this.callChain=callChain;
    }
    static AgentExecutionContext root(AgentBus bus,AgentExecutionScope scope){return new AgentExecutionContext(bus,scope,List.of());}
    AgentRequest bind(AgentBus owner,AgentRequest request){
        active();if(bus!=owner)throw new SecurityException("AGENT_BUS_BINDING_DENIED");
        return scope.bind(request,!callChain.isEmpty());
    }
    AgentExecutionContext enter(AgentType type){
        active();var next=new ArrayList<>(callChain);next.add(type);return new AgentExecutionContext(bus,scope,List.copyOf(next));
    }
    void close(){closed=true;}
    private void active(){if(closed)throw new SecurityException("AGENT_CONTEXT_CLOSED");}
    boolean contains(AgentType type){active();return callChain.contains(type);}
    int depth(){active();return callChain.size();}
    java.util.UUID correlation(){active();return scope.correlation();}
    void permit(){active();scope.permit();}
    void recheck(){active();scope.recheck();}
    void remember(AgentType type,AgentResult result){active();scope.remember(type,result);}
    public Optional<AgentResult> resultOf(AgentType type){active();return scope.resultOf(type);}
    public AgentResult call(AgentType type,AgentRequest request){active();return bus.invoke(type,request,this);}
    public Map<AgentType,AgentResult> snapshot(){active();return scope.snapshot();}
    public List<AgentType> callChain(){return callChain;}
}
