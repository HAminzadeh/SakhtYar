package com.sakhtyar.agents.core;

import com.sakhtyar.agents.conversation.AgentConversationService;
import com.sakhtyar.agents.security.AgentDataAdmission;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import java.util.*;
import java.util.concurrent.CancellationException;

/** Synchronous, thread-confined execution binding. Never constructed from request metadata alone.
 * Local lifetime/count limits do not account for actual LLM/provider attempts or hard-cancel I/O.
 */
final class AgentExecutionScope {
    private static final int MAX_CALLS=32;
    private static final long MAX_NANOS=java.time.Duration.ofMinutes(5).toNanos();
    private final UUID correlation=AgentTraceContext.newExecutionCorrelation();
    private final Thread owner=Thread.currentThread();
    private final long started=System.nanoTime();
    private final AgentDataAdmission admission;
    private final AgentConversationService conversations;
    private final Map<AgentType,AgentResult> results=new EnumMap<>(AgentType.class);
    private Authentication authentication;
    private String actor;
    private Set<String> authorities;
    private AgentRequest request;
    private int calls;
    private boolean invalid;
    AgentExecutionScope(AgentDataAdmission admission,AgentConversationService conversations){this.admission=Objects.requireNonNull(admission);this.conversations=Objects.requireNonNull(conversations);}
    private void checkThread(){
        if(Thread.currentThread()!=owner)throw denied();
        if(invalid)throw denied();
        if(com.sakhtyar.airuntime.api.RuntimeSafety.stopped()){invalid=true;results.clear();throw denied();}
        if(Thread.currentThread().isInterrupted()){invalid=true;results.clear();throw new CancellationException("AGENT_CANCELLED");}
        if(System.nanoTime()-started>=MAX_NANOS){invalid=true;results.clear();throw new CancellationException("AGENT_EXECUTION_EXPIRED");}
    }
    private static Authentication current(){
        Authentication a=SecurityContextHolder.getContext().getAuthentication();
        if(a==null||!a.isAuthenticated()||a.getName()==null||a.getName().isBlank()||a.getAuthorities()==null)throw denied();
        return a;
    }
    private static Set<String> codes(Authentication a){
        var s=new HashSet<String>();for(var g:a.getAuthorities()){
            if(g==null||g.getAuthority()==null||g.getAuthority().isBlank())throw denied();s.add(g.getAuthority());
        }return Set.copyOf(s);
    }
    AgentRequest bind(AgentRequest supplied,boolean nested){
        checkThread();
        AgentRequest frozen=AgentInputSnapshot.copy(supplied);
        if(request==null){
            if(nested)throw denied();
            authentication=current();actor=authentication.getName();authorities=codes(authentication);
            request=frozen;
            recheck();
        }else{
            recheck();
            if(!Objects.equals(request.requestId(),frozen.requestId())||!Objects.equals(request.conversationId(),frozen.conversationId())||!Objects.equals(request.caseId(),frozen.caseId())||!request.message().equals(frozen.message()))throw denied();
            if(!request.equals(frozen)){
                // The existing orchestrator may add missing normalized parameters once outside an active Agent.
                // Never reuse earlier cached results for different input values.
                if(nested||!frozen.parameters().entrySet().containsAll(request.parameters().entrySet()))throw denied();
                results.clear();request=frozen;
            }
        }
        return request;
    }
    void recheck(){
        checkThread();if(request==null)throw denied();
        try{
            sameAuthentication();
            if(!actor.equals(admission.requireCase(request.caseId())))throw denied();
            sameAuthentication();
            conversations.requireConversation(request.conversationId(),request.caseId());
            sameAuthentication();checkThread();
        }catch(RuntimeException ex){invalid=true;results.clear();throw ex;}
    }
    private void sameAuthentication(){var a=current();if(a!=authentication||!actor.equals(a.getName())||!authorities.equals(codes(a)))throw denied();}
    UUID correlation(){checkThread();return correlation;}
    void permit(){checkThread();if(calls>=MAX_CALLS)throw new IllegalStateException("AGENT_CALL_LIMIT");calls++;}
    void remember(AgentType type,AgentResult result){recheck();results.put(type,result);}
    Optional<AgentResult> resultOf(AgentType type){recheck();return Optional.ofNullable(results.get(type));}
    Map<AgentType,AgentResult> snapshot(){recheck();return Map.copyOf(results);}
    private static SecurityException denied(){return new SecurityException("AGENT_EXECUTION_BINDING_DENIED");}
}
