package com.sakhtyar.bootstrap;

import static com.sakhtyar.bootstrap.Ai14AutomationPolicy.*;
import com.sakhtyar.agents.security.AgentDataAdmission;
import com.sakhtyar.airuntime.api.RuntimeSafety;
import com.sakhtyar.document.intelligence.DocumentIntelligenceJobService;
import com.sakhtyar.intelligence.api.IntelligenceDtos.ExecuteWorkflowRequest;
import com.sakhtyar.intelligence.api.IntelligenceDtos.StepRequest;
import com.sakhtyar.intelligence.application.WorkflowExecutor;
import com.sakhtyar.intelligence.domain.WorkflowDefinition;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.*;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/** Synchronous manual admission around AI-04. The existing execution and step tables are the sole run store.
 * One database transaction covers lock, deduplication, read-only workflow and terminal records.
 * Never call write-capable components from this admission. No background identity or external effects.
 */
@Service
public class Ai14AutomationService {
    // Fixed application advisory lock namespace; transaction-scoped, cluster-wide for this database.
    private static final long LOCK = 0x53414B4854414934L;
    private final JdbcTemplate jdbc;
    private final PlatformTransactionManager transactions;
    private final WorkflowExecutor executor;
    private final AgentDataAdmission admission;
    private final DocumentIntelligenceJobService documents;
    private final boolean enabled;
    public Ai14AutomationService(JdbcTemplate jdbc, PlatformTransactionManager transactions, WorkflowExecutor executor,
            AgentDataAdmission admission, DocumentIntelligenceJobService documents,
            @Value("${sakhtyar.ai.automation.enabled:false}") boolean enabled){
        this.jdbc=jdbc;this.transactions=transactions;this.executor=executor;this.admission=admission;this.documents=documents;this.enabled=enabled;
    }
    public record Catalog(boolean enabled,boolean emergencyStopped,boolean schedulerEnabled,boolean externalEffectsEnabled,List<Ai14AutomationPolicy.Process> processes){}
    public record Preview(String definitionVersion,Definition definition,String componentId,String effect,String currentState,int timeoutSeconds){}
    public record StepView(String stepId,String componentId,String status,String reasonCode,Instant startedAt,Instant completedAt){}
    public record RunView(UUID id,String status,Instant startedAt,Instant completedAt,List<StepView> steps){}
    private record Stored(UUID id,String workflowId,String version,String artifact,String status,Instant startedAt,Instant completedAt){}
    private record Caller(Authentication auth,String actor,Set<String> authorities,long started){}
    private static ResponseStatusException fail(HttpStatus code,String reason){return new ResponseStatusException(code,reason);}
    private Caller caller(){
        String actor=admission.requireActor();
        var auth=SecurityContextHolder.getContext().getAuthentication();
        var authorities=new HashSet<String>();
        for(var g:auth.getAuthorities()) {if(g==null || g.getAuthority()==null)throw fail(HttpStatus.FORBIDDEN,"AUTOMATION_ACCESS_DENIED");authorities.add(g.getAuthority());}
        if(actor.length()>150 || authorities.contains("ROLE_TESTER") || !authorities.containsAll(Set.of("AGENT_USE","CASE_READ")))throw fail(HttpStatus.FORBIDDEN,"AUTOMATION_ACCESS_DENIED");
        return new Caller(auth,actor,Set.copyOf(authorities),System.nanoTime());
    }
    private void check(Caller expected){
        var now=caller();
        if(now.auth()!=expected.auth() || !now.actor().equals(expected.actor()) || !now.authorities().equals(expected.authorities()))throw fail(HttpStatus.FORBIDDEN,"AUTOMATION_AUTH_CHANGED");
        if(!enabled || RuntimeSafety.stopped() || Thread.currentThread().isInterrupted())throw fail(HttpStatus.SERVICE_UNAVAILABLE,"AUTOMATION_DISABLED_OR_STOPPED");
        if(System.nanoTime()-expected.started()>=java.time.Duration.ofSeconds(TIMEOUT_SECONDS).toNanos())throw fail(HttpStatus.SERVICE_UNAVAILABLE,"AUTOMATION_TIMEOUT");
        if(!"REAL".equals(jdbc.queryForObject("select coalesce(nullif(current_setting('app.sakhtyar_scope',true),''),'REAL')",String.class)))throw fail(HttpStatus.FORBIDDEN,"AUTOMATION_SCOPE_DENIED");
    }
    private <T> T inTransaction(boolean readOnly,Supplier<T> operation){
        var tx=new TransactionTemplate(transactions);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        tx.setTimeout(TIMEOUT_SECONDS);tx.setReadOnly(readOnly);
        T result=tx.execute(s->{
            // Fail closed if a misconfigured transaction manager leaves JDBC in autocommit.
            var ds=jdbc.getDataSource();
            if(ds==null || !TransactionSynchronizationManager.isActualTransactionActive())throw fail(HttpStatus.SERVICE_UNAVAILABLE,"AUTOMATION_TRANSACTION_REQUIRED");
            var connection=DataSourceUtils.getConnection(ds);
            try{
                if(connection.getAutoCommit() || !DataSourceUtils.isConnectionTransactional(connection,ds))throw fail(HttpStatus.SERVICE_UNAVAILABLE,"AUTOMATION_TRANSACTION_REQUIRED");
            }catch(SQLException ex){throw fail(HttpStatus.SERVICE_UNAVAILABLE,"AUTOMATION_TRANSACTION_REQUIRED");}
            finally{DataSourceUtils.releaseConnection(connection,ds);}
            return operation.get();
        });
        if(result==null)throw fail(HttpStatus.SERVICE_UNAVAILABLE,"AUTOMATION_TRANSACTION_FAILED");
        return result;
    }
    private String authorize(Caller c,Target t){
        check(c);
        if(t.definition()==Definition.DOCUMENT_REVIEW){
            if(!c.authorities().contains("DOCUMENT_READ"))throw fail(HttpStatus.FORBIDDEN,"AUTOMATION_DOCUMENT_ACCESS_DENIED");
            var state=documents.status(t.documentId()); // AI-08 verifies current case scope and ACL.
            if(!state.enabled())return "DOCUMENT_DISABLED";
            if(!state.supported())return "DOCUMENT_UNSUPPORTED";
            return state.job()==null?"NEEDS_DOCUMENT_JOB":state.job().status();
        }
        return "MARKET_READ_ONLY";
    }
    public Catalog catalog(){caller();return new Catalog(enabled,RuntimeSafety.stopped(),false,false,Ai14AutomationPolicy.catalog());}
    public SchedulePreview schedulePreview(ScheduleRequest r){caller();return schedule(r);}
    public Preview preview(Target input){
        var t=validate(input);var c=caller();
        return inTransaction(true,()->{var state=authorize(c,t);check(c);return new Preview(VERSION,t.definition(),component(t.definition()),"READ_ONLY",state,TIMEOUT_SECONDS);});
    }
    public RunView run(Trigger input){
        var request=validate(input);var t=request.target();var c=caller();
        return inTransaction(false,()->{
            authorize(c,t);
            if(!Boolean.TRUE.equals(jdbc.queryForObject("select pg_try_advisory_xact_lock(?)",Boolean.class,LOCK)))throw fail(HttpStatus.CONFLICT,"AUTOMATION_BUSY_RETRY_SAME_EVENT");
            String workflow=workflowId(c.actor(),request.eventId()), artifact=artifact(t);
            var previous=jdbc.query("select id,workflow_id,workflow_version,input_artifact_id,status,started_at,completed_at from intelligence_workflow_execution where workflow_id=? order by started_at desc limit 2",(rs,i)->stored(rs),workflow);
            if(!previous.isEmpty()){
                var old=previous.getFirst();
                if(previous.size()!=1 || !VERSION.equals(old.version()) || !artifact.equals(old.artifact()) || old.completedAt()==null || "RUNNING".equals(old.status()))throw fail(HttpStatus.CONFLICT,"AUTOMATION_EVENT_CONFLICT");
                var result=view(old,t);authorize(c,t);check(c);return result;
            }
            Long recent=jdbc.queryForObject("select count(*) from intelligence_workflow_execution where workflow_id like ? and started_at>=now()-interval '1 minute'",Long.class,actorPrefix(c.actor())+"%");
            if(recent==null || recent>=RUNS_PER_MINUTE)throw fail(HttpStatus.TOO_MANY_REQUESTS,"AUTOMATION_RATE_LIMIT");
            var step=new StepRequest("inspect",component(t.definition()),List.of(),WorkflowDefinition.Condition.ALL_SUCCESS,VERSION,TIMEOUT_SECONDS,WorkflowDefinition.FailurePolicy.STOP_WORKFLOW);
            check(c);
            var result=executor.execute(new ExecuteWorkflowRequest(workflow,VERSION,List.of(step),artifact,Map.of()));
            authorize(c,t);check(c);
            UUID id=UUID.fromString(result.executionId());
            var rows=jdbc.query("select id,workflow_id,workflow_version,input_artifact_id,status,started_at,completed_at from intelligence_workflow_execution where id=? and workflow_id=?",(rs,i)->stored(rs),id,workflow);
            if(rows.size()!=1 || rows.getFirst().completedAt()==null || "RUNNING".equals(rows.getFirst().status()) || !artifact.equals(rows.getFirst().artifact()))throw fail(HttpStatus.SERVICE_UNAVAILABLE,"AUTOMATION_RECEIPT_INVALID");
            var response=view(rows.getFirst(),t);check(c);return response;
        });
    }
    public List<RunView> history(Target input){
        var t=validate(input);var c=caller();
        return inTransaction(true,()->{
            authorize(c,t);
            var rows=jdbc.query("""
                select id,workflow_id,workflow_version,input_artifact_id,status,started_at,completed_at
                from intelligence_workflow_execution where workflow_id like ? and workflow_version=? and input_artifact_id=?
                and completed_at is not null and status<>'RUNNING' order by started_at desc,id limit ?
                """,(rs,i)->stored(rs),actorPrefix(c.actor())+"%",VERSION,artifact(t),HISTORY_LIMIT);
            var result=rows.stream().map(r->view(r,t)).toList();authorize(c,t);check(c);return result;
        });
    }
    private Stored stored(ResultSet rs)throws SQLException{
        return new Stored(rs.getObject("id",UUID.class),rs.getString("workflow_id"),rs.getString("workflow_version"),rs.getString("input_artifact_id"),rs.getString("status"),instant(rs,"started_at"),instant(rs,"completed_at"));
    }
    private Instant instant(ResultSet rs,String key)throws SQLException{var t=rs.getTimestamp(key);return t==null?null:t.toInstant();}
    private String reason(Definition d,String state){
        if(state==null)return "AUTOMATION_RESULT_INVALID";
        if(d==Definition.MARKET_FRESHNESS)return switch(state){
            case "COMPLETED" -> "MARKET_FRESHNESS_CONFIRMED";
            case "PARTIAL" -> "MARKET_STALE";
            case "NEEDS_INPUT" -> "MARKET_NO_DATA";
            case "CANCELLED" -> "AUTOMATION_CANCELLED";
            default -> "MARKET_CHECK_FAILED";
        };
        return switch(state){
            case "COMPLETED" -> "REVIEWED_DRAFT_ONLY";
            case "APPROVAL_REQUIRED" -> "HUMAN_REVIEW_REQUIRED";
            case "PARTIAL" -> "DOCUMENT_PENDING";
            case "NEEDS_INPUT" -> "DOCUMENT_JOB_OR_SUPPORT_REQUIRED";
            case "CANCELLED" -> "AUTOMATION_CANCELLED";
            default -> "DOCUMENT_NOT_ACCEPTED_OR_CHECK_FAILED";
        };
    }
    private RunView view(Stored r,Target t){
        var steps=jdbc.query("select step_id,component_id,status,started_at,completed_at from intelligence_workflow_step where execution_id=? order by started_at,id limit 2",
            (rs,i)->new StepView(rs.getString("step_id"),rs.getString("component_id"),rs.getString("status"),reason(t.definition(),rs.getString("status")),instant(rs,"started_at"),instant(rs,"completed_at")),r.id());
        if(!VERSION.equals(r.version()) || r.completedAt()==null || !Set.of("COMPLETED","PARTIAL","NEEDS_INPUT","APPROVAL_REQUIRED","FAILED","CANCELLED").contains(r.status()) || steps.size()!=1 || !"inspect".equals(steps.getFirst().stepId()) || !component(t.definition()).equals(steps.getFirst().componentId()) || steps.getFirst().completedAt()==null || !r.status().equals(steps.getFirst().status()))throw fail(HttpStatus.CONFLICT,"AUTOMATION_RECEIPT_INVALID");
        return new RunView(r.id(),r.status(),r.startedAt(),r.completedAt(),List.copyOf(steps));
    }
}
