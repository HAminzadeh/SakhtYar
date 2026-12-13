package com.sakhtyar.intelligence.application;

import static com.sakhtyar.intelligence.api.IntelligenceDtos.*;
import static com.sakhtyar.intelligence.domain.IntelligenceComponent.Outcome;
import com.sakhtyar.intelligence.domain.*;
import java.time.Instant;
import java.sql.Timestamp;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.concurrent.Callable;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class WorkflowExecutor {
    private final ComponentRegistry registry;
    private final WorkflowDagValidator validator;
    private final JdbcTemplate jdbc;
    private final WorkflowParallelExecutor parallel=new WorkflowParallelExecutor();
    @Value("${app.intelligence.parallel.enabled:false}")
    private boolean parallelEnabled;
    @PreDestroy void closeParallel(){parallel.close();}
    public WorkflowExecutor(ComponentRegistry registry,WorkflowDagValidator validator,JdbcTemplate jdbc){
        this.registry=registry;this.validator=validator;this.jdbc=jdbc;
    }
    public ExecutionResponse execute(ExecuteWorkflowRequest r){
        Admission caller=Admission.capture();
        if(r==null || r.steps()==null || r.steps().size()>32 || r.steps().stream().anyMatch(Objects::isNull))
            throw new IllegalArgumentException("WORKFLOW_DEFINITION_INVALID");
        if(r.inputArtifactId()!=null && r.inputArtifactId().length()>300)throw new IllegalArgumentException("WORKFLOW_INPUT_INVALID");
        var workflow=new WorkflowDefinition(r.workflowId(),r.version(),r.steps().stream().map(x->
                new WorkflowDefinition.Step(x.id(),x.componentId(),x.dependsOn()==null?List.of():x.dependsOn(),x.condition(),x.componentVersion(),x.timeoutSeconds(),x.failurePolicy())).toList());
        var levels=validator.levels(workflow);
        WorkflowExecutionPolicy.validateContracts(workflow,registry);
        for(var step:workflow.steps())caller.require(registry.find(step.componentId()).orElseThrow());
        Map<String,Object> initial=WorkflowInputSnapshot.copy(r.config());
        // These keys are server-owned, not an authorization or permission mechanism.
        if(initial.containsKey("dependencyOutputs")||initial.containsKey("dependencyStatuses"))
            throw new IllegalArgumentException("WORKFLOW_RESERVED_CONFIG");
        // Keep the existing component-specific input contract; each component remains responsible for case ACL.
        UUID execution=UUID.randomUUID(); Instant started=Instant.now();
        caller.check();
        jdbc.update("""
            insert into intelligence_workflow_execution(id,workflow_id,workflow_version,status,input_artifact_id,started_at)
            values (?,?,?,?,?,?)
            """,execution,workflow.id(),workflow.version(),"RUNNING",r.inputArtifactId(),Timestamp.from(started));
        Map<String,String> outputs=new LinkedHashMap<>();
        Map<String,Outcome> outcomes=new LinkedHashMap<>();
        List<StepResult> results=new ArrayList<>();
        boolean barrier=false;
        try{
            for(var level:levels){
                for(int index=0;index<level.size();){
                    caller.check();
                    var first=level.get(index);
                    if(barrier||!WorkflowExecutionPolicy.eligible(first,outcomes)){
                        record(execution,first,Outcome.SKIPPED,null,null,"WORKFLOW_DEPENDENCY_BLOCKED",Instant.now());
                        outcomes.put(first.id(),Outcome.SKIPPED);
                        results.add(new StepResult(first.id(),first.componentId(),"SKIPPED",null,Map.of(),"WORKFLOW_DEPENDENCY_BLOCKED"));
                        index++;continue;
                    }
                    List<Invocation> batch=new ArrayList<>();
                    batch.add(invocation(execution,first,r.inputArtifactId(),initial,outputs,outcomes));
                    if(parallelEnabled && parallelSafe(first)){
                        while(batch.size()<4 && index+batch.size()<level.size()){
                            var next=level.get(index+batch.size());
                            if(!parallelSafe(next)||!WorkflowExecutionPolicy.eligible(next,outcomes))break;
                            // Same registered component instance is not concurrently reused within one batch.
                            if(batch.stream().anyMatch(x->x.step().componentId().equals(next.componentId())))break;
                            batch.add(invocation(execution,next,r.inputArtifactId(),initial,outputs,outcomes));
                        }
                    }
                    List<Attempt> attempts;
                    if(batch.size()==1){attempts=List.of(attempt(batch.getFirst(),caller,workflow));}
                    else{
                        List<Callable<Attempt>> calls=batch.stream().<Callable<Attempt>>map(in->()->{
                            var context=SecurityContextHolder.createEmptyContext();context.setAuthentication(caller.auth());
                            SecurityContextHolder.setContext(context);
                            try{return attempt(in,caller,workflow);}finally{SecurityContextHolder.clearContext();}
                        }).toList();
                        long batchStart=System.nanoTime();
                        long batchLimit=batch.stream().mapToLong(x->java.time.Duration.ofSeconds(x.step().timeoutSeconds()).toNanos()).min().orElseThrow();
                        attempts=parallel.execute(calls,()->Math.min(caller.remainingNanos(),batchLimit-(System.nanoTime()-batchStart)));
                    }
                    caller.check();
                    // Publish in definition order, never in completion order. DB writes stay on caller thread.
                    for(var a:attempts){
                        caller.check();
                        var step=a.invocation().step();var outcome=a.outcome();var value=a.value();
                        String output=outcome==Outcome.COMPLETED && value!=null?value.outputArtifactId():null;
                        record(execution,step,outcome,a.invocation().context().inputArtifactId(),output,a.error(),a.started());
                        if(output!=null) outputs.put(step.id(),output);
                        outcomes.put(step.id(),outcome);
                        results.add(new StepResult(step.id(),step.componentId(),outcome.name(),output,
                                value==null||value.metrics()==null?Map.of():Collections.unmodifiableMap(new LinkedHashMap<>(value.metrics())),a.error()));
                        if(outcome==Outcome.APPROVAL_REQUIRED || outcome==Outcome.CANCELLED ||
                                (outcome==Outcome.FAILED && step.failurePolicy()==WorkflowDefinition.FailurePolicy.STOP_WORKFLOW))barrier=true;
                    }
                    index+=batch.size();
                }
            }
            caller.check();
        }catch(CancellationException ex){
            // Do not publish component results on cancellation; terminal state is best-effort metadata only.
            finishOnFailure(execution,Outcome.CANCELLED,"WORKFLOW_CANCELLED",ex);throw ex;
        }catch(SecurityException|ResponseStatusException ex){
            finishOnFailure(execution,Outcome.FAILED,"WORKFLOW_ADMISSION_REJECTED",ex);throw ex;
        }catch(RuntimeException ex){
            finishOnFailure(execution,Outcome.FAILED,"WORKFLOW_INFRASTRUCTURE_FAILED",ex);throw ex;
        }
        Outcome status=WorkflowExecutionPolicy.aggregate(outcomes.values()); Instant done=Instant.now();
        finish(execution,status,done,status==Outcome.FAILED?"COMPONENT_EXECUTION_FAILED":null);
        return new ExecutionResponse(execution.toString(),workflow.id(),workflow.version(),status.name(),started,done,List.copyOf(results));
    }
    private record Invocation(WorkflowDefinition.Step step,IntelligenceComponent.ComponentContext context){}
    private record Attempt(Invocation invocation,Outcome outcome,IntelligenceComponent.ComponentResult value,String error,Instant started){}
    private boolean parallelSafe(WorkflowDefinition.Step s){
        var c=registry.find(s.componentId()).orElseThrow();
        return c.parallelReadOnly()&&!c.descriptor().aiRequired();
    }
    private Invocation invocation(UUID execution,WorkflowDefinition.Step step,String rootInput,Map<String,Object> initial,
                                  Map<String,String> outputs,Map<String,Outcome> outcomes){
        var deps=WorkflowExecutionPolicy.dependencyOutputs(step,outputs,outcomes);
        var config=new LinkedHashMap<>(initial);config.put("dependencyOutputs",deps);
        var statuses=new LinkedHashMap<String,String>();for(String id:step.dependsOn())statuses.put(id,outcomes.get(id).name());
        config.put("dependencyStatuses",Collections.unmodifiableMap(statuses));
        String input=step.dependsOn().isEmpty()?rootInput:step.dependsOn().size()==1?deps.get(step.dependsOn().getFirst()):null;
        return new Invocation(step,new IntelligenceComponent.ComponentContext(execution.toString(),input,Collections.unmodifiableMap(config)));
    }
    private Attempt attempt(Invocation invocation,Admission caller,WorkflowDefinition workflow){
        caller.check();Instant started=Instant.now();long monotonicStart=System.nanoTime();
        try{
            var step=invocation.step();
            var component=registry.find(step.componentId()).orElseThrow();
            caller.require(component);
            var value=component.execute(invocation.context());
            caller.check();
            caller.require(registry.find(step.componentId()).orElseThrow());
            if(System.nanoTime()-monotonicStart>=java.time.Duration.ofSeconds(step.timeoutSeconds()).toNanos())throw new CancellationException("WORKFLOW_STEP_EXPIRED");
            if(value==null || (value.outputArtifactId()!=null && value.outputArtifactId().length()>300))throw new IllegalStateException("WORKFLOW_RESULT_INVALID");
            if(value.outcome()==Outcome.COMPLETED && value.outputArtifactId()==null && workflow.steps().stream().anyMatch(s->s.dependsOn().contains(step.id())))
                throw new IllegalStateException("WORKFLOW_OUTPUT_REQUIRED");
            return new Attempt(invocation,value.outcome(),value,null,started);
        }catch(SecurityException|ResponseStatusException ex){throw ex;}
        catch(InterruptedException ex){Thread.currentThread().interrupt();throw new CancellationException("WORKFLOW_CANCELLED");}
        catch(CancellationException ex){throw ex;}
        catch(Exception ex){caller.check();return new Attempt(invocation,Outcome.FAILED,null,"COMPONENT_EXECUTION_FAILED",started);}
    }
    private void record(UUID run,WorkflowDefinition.Step s,Outcome outcome,String input,String output,String error,Instant started){
        jdbc.update("""
            insert into intelligence_workflow_step(id,execution_id,step_id,component_id,status,input_artifact_id,output_artifact_id,error_message,started_at,completed_at)
            values (?,?,?,?,?,?,?,?,?,?)
            """,UUID.randomUUID(),run,s.id(),s.componentId(),outcome.name(),input,output,error,Timestamp.from(started),Timestamp.from(Instant.now()));
    }
    private void finishOnFailure(UUID run,Outcome status,String code,RuntimeException original){
        try{finish(run,status,Instant.now(),code);}catch(RuntimeException failure){original.addSuppressed(failure);}
    }
    private void finish(UUID run,Outcome status,Instant done,String error){
        jdbc.update("update intelligence_workflow_execution set status=?,completed_at=?,error_message=? where id=?",status.name(),Timestamp.from(done),error,run);
    }
    private record Admission(Authentication auth,String actor,Set<String> authorities,long started){
        static Admission capture(){
            var a=SecurityContextHolder.getContext().getAuthentication();
            if(a==null || !a.isAuthenticated() || a instanceof AnonymousAuthenticationToken || a.getName()==null || a.getName().isBlank() || a.getAuthorities()==null)
                throw new SecurityException("WORKFLOW_ACCESS_DENIED");
            var codes=new HashSet<String>();
            for(var g:a.getAuthorities()){
                if(g==null||g.getAuthority()==null||g.getAuthority().isBlank())throw new SecurityException("WORKFLOW_ACCESS_DENIED");
                codes.add(g.getAuthority());
            }
            if(codes.contains("ROLE_TESTER")||!codes.contains("AGENT_USE"))throw new SecurityException("WORKFLOW_ACCESS_DENIED");
            return new Admission(a,a.getName(),Set.copyOf(codes),System.nanoTime());
        }
        void require(IntelligenceComponent c){
            check();Set<String> required=c.requiredAuthorities();
            if(required==null||required.stream().anyMatch(x->x==null||x.isBlank())||!authorities.containsAll(required))throw new SecurityException("WORKFLOW_COMPONENT_ACCESS_DENIED");
        }
        long remainingNanos(){return java.time.Duration.ofMinutes(5).toNanos()-(System.nanoTime()-started);}
        void check(){
            var now=capture();
            if(now.auth!=auth||!actor.equals(now.actor)||!authorities.equals(now.authorities))throw new SecurityException("WORKFLOW_AUTH_CHANGED");
            if(Thread.currentThread().isInterrupted()||remainingNanos()<=0)
                throw new CancellationException("WORKFLOW_CANCELLED_OR_EXPIRED");
        }
    }
}
