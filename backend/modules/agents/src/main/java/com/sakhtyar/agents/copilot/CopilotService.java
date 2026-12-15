package com.sakhtyar.agents.copilot;

import static com.sakhtyar.agents.copilot.CopilotContract.*;
import com.sakhtyar.agents.core.AgentType;
import com.sakhtyar.audit.application.AuditService;
import com.sakhtyar.agents.provider.AiModelRegistry;
import com.sakhtyar.agents.security.AgentDataAdmission;
import com.sakhtyar.agents.toolcalling.CaseToolService;
import com.sakhtyar.agents.toolcalling.ToolSpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.Semaphore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** No model, remote connector or domain mutation. Authorization stays on the request thread. */
@Service
public final class CopilotService {
    private final AgentDataAdmission admission; private final CaseToolService tools; private final AiModelRegistry models;
    private final AuditService audit; private final boolean enabled; private final CopilotRuns runs=new CopilotRuns(Clock.systemUTC());
    private final Semaphore execution=new Semaphore(4);
    public CopilotService(AgentDataAdmission admission,CaseToolService tools,AiModelRegistry models,AuditService audit,
                          @Value("${sakhtyar.ai.copilot.enabled:false}") boolean enabled){this.admission=admission;this.tools=tools;this.models=models;this.audit=audit;this.enabled=enabled;}
    public record Capability(boolean enabled, List<Topic> topics, boolean modelInvoked, boolean writeEnabled) {}
    public Capability capability(Scope scope,UUID caseId){var owner=owner(scope,caseId);return new Capability(enabled&&!com.sakhtyar.airuntime.api.RuntimeSafety.stopped(),topics(scope).stream().filter(t->t!=Topic.PROPERTY||owner.permissions().contains("PROPERTY_READ")).sorted().toList(),false,false);}
    public Ticket create(Request r){var owner=active(r.scope(),r.caseId());requireTopic(owner,r.topic());return runs.create(owner,r,digest(r.question()));}
    public void execute(UUID id,Request r){var owner=active(r.scope(),r.caseId());requireTopic(owner,r.topic());
        if(!execution.tryAcquire())throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"COPILOT_BUSY");
        try{runs.execute(owner,id,r,digest(r.question()),()->recheck(owner),()->{recheck(owner);audit.record("COPILOT_RUN",id,"COPILOT_START",Map.of("scope",owner.scope().name(),"readOnly",true,"schemaVersion",VERSION));Answer a=answer(owner,r.topic(),id);recheck(owner);audit.record("COPILOT_RUN",id,"COPILOT_FINISH",Map.of("scope",owner.scope().name(),"readOnly",true,"status",a.status().name()));return a;});}finally{execution.release();}}
    public Page events(UUID id,Scope scope,UUID caseId,int after){var owner=active(scope,caseId);var page=runs.events(owner,id,after);recheck(owner);return page;}
    public void cancel(UUID id,Scope scope,UUID caseId){runs.cancel(owner(scope,caseId),id);}
    public void clear(UUID id,Scope scope,UUID caseId){runs.clear(owner(scope,caseId),id);}
    private Answer answer(CopilotRuns.Owner owner,Topic topic,UUID correlation){
        return switch(owner.scope()){
            case GENERAL -> CopilotAnswers.general(topic,owner.permissions());
            case ADMIN -> CopilotAnswers.admin(topic,models.isEnabled(),models.activeProvider().isPresent(),owner.permissions(),correlation);
            case CASE -> {
                var spec=switch(topic){case SUMMARY->ToolSpec.CASE_SUMMARY;case PROPERTY->ToolSpec.PROPERTY_FACTS;case FEASIBILITY->ToolSpec.FEASIBILITY_SUMMARY;case FINANCE->ToolSpec.FINANCIAL_SUMMARY;case REGULATION->ToolSpec.REGULATION_EVIDENCE;case CONTRACT->ToolSpec.CONTRACT_REVIEW;default->throw new IllegalArgumentException("COPILOT_TOPIC");};
                var result=tools.read(owner.caseId(),AgentType.RESEARCH,spec.id(),ToolSpec.VERSION,Map.of());
                if(result.status().name().equals("DENIED"))throw denied();
                Answer a=CopilotAnswers.fromTool(topic,result.status().name(),result.data(),result.missingFields(),spec.owner(),result.version(),result.correlationId());
                yield new Answer(a.status(),a.text(),a.facts(),a.evidence(),a.missingFields(),List.of(new Link("بازگشت به فرم‌های پرونده","/cases/"+owner.caseId())),a.assumptions(),a.draft());
            }
        };
    }
    private CopilotRuns.Owner active(Scope s,UUID id){var o=owner(s,id);if(!enabled||com.sakhtyar.airuntime.api.RuntimeSafety.stopped())throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"COPILOT_DISABLED");return o;}
    private static void requireTopic(CopilotRuns.Owner o,Topic topic){if(topic==Topic.PROPERTY&&!o.permissions().contains("PROPERTY_READ"))throw denied();}
    private void recheck(CopilotRuns.Owner expected){if(Thread.currentThread().isInterrupted()||!enabled||com.sakhtyar.airuntime.api.RuntimeSafety.stopped()||!expected.equals(owner(expected.scope(),expected.caseId())))throw denied();}
    private CopilotRuns.Owner owner(Scope s,UUID id){
        if(s==null||(s==Scope.CASE)!=(id!=null))throw new IllegalArgumentException("COPILOT_SCOPE");
        var a=SecurityContextHolder.getContext().getAuthentication();
        if(a==null||!a.isAuthenticated()||a instanceof AnonymousAuthenticationToken||a.getName()==null||a.getName().isBlank()||a.getAuthorities()==null)throw denied();
        Set<String> codes=new HashSet<>();for(var g:a.getAuthorities()){if(g==null||g.getAuthority()==null||g.getAuthority().isBlank())throw denied();codes.add(g.getAuthority());}
        if(!codes.contains("AGENT_USE")||codes.contains("ROLE_TESTER"))throw denied();
        if(s==Scope.CASE&&!codes.contains("CASE_READ"))throw denied();
        if(s==Scope.ADMIN&&(!codes.contains("ROLE_ADMIN")||(!codes.contains("AI_MANAGE")&&!codes.contains("OPERATIONS_READ"))))throw denied();
        String actor;try{actor=s==Scope.CASE?admission.requireCase(id):admission.requireActor();}catch(ResponseStatusException ex){throw denied();}
        if(!a.getName().equals(actor)||SecurityContextHolder.getContext().getAuthentication()!=a)throw denied();
        return new CopilotRuns.Owner(actor,codes,s,id);
    }
    private static SecurityException denied(){return new SecurityException("COPILOT_ACCESS_DENIED");}
    private static String digest(String value){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}catch(java.security.NoSuchAlgorithmException impossible){throw new IllegalStateException("COPILOT_DIGEST_UNAVAILABLE");}}
}
