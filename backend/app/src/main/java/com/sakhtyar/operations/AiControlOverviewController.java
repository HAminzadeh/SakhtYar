package com.sakhtyar.operations;

import com.sakhtyar.agents.control.ControlPlaneAdmission;
import com.sakhtyar.audit.application.AuditService;
import com.sakhtyar.agents.toolcalling.ToolSpec;
import com.sakhtyar.intelligence.application.*;
import com.sakhtyar.intelligence.domain.WorkflowDefinition;
import com.sakhtyar.intelligence.domain.IntelligenceComponent;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import java.util.concurrent.Semaphore;
import org.springframework.core.env.Environment;
import org.springframework.dao.DataAccessException;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

/** Aggregate metadata only. Never queries prompt, document, memory or interaction contents. */
@RestController
@RequestMapping("/api/v1/admin/ai/control")
public class AiControlOverviewController {
    private final JdbcTemplate jdbc;private final AuditService audit;private final Environment env;private final ComponentRegistry registry;private final WorkflowDagValidator validator;
    private final Semaphore permits=new Semaphore(2);
    public AiControlOverviewController(JdbcTemplate jdbc,AuditService audit,Environment env,ComponentRegistry registry,WorkflowDagValidator validator){this.jdbc=jdbc;this.audit=audit;this.env=env;this.registry=registry;this.validator=validator;}
    public record Metric(String status,Map<String,Object> values){}
    public record Overview(Instant observedAt,int hours,String agent,String model,Map<String,Metric> sections,Map<String,Boolean> configuredFlags,List<ToolSpec.Descriptor> tools,List<IntelligenceComponent.ComponentDescriptor> components){}
    @GetMapping("/overview") public ResponseEntity<Overview> overview(@RequestParam(defaultValue="24") int hours,@RequestParam(defaultValue="") String agent,@RequestParam(defaultValue="") String model){
        var access=ControlPlaneAdmission.capture();
        if(!Set.of(1,24,168).contains(hours)||!agent.matches("[A-Za-z0-9_-]{0,64}")||!model.matches("[A-Za-z0-9_.:/@-]{0,128}"))throw invalid();
        if(!permits.tryAcquire())throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,"AI_CONTROL_CAPACITY");
        try{
            Instant end=Instant.now();Instant start=end.minus(Duration.ofHours(hours));String agentFilter=agent.toUpperCase(Locale.ROOT);
            Map<String,Metric> sections=new LinkedHashMap<>();
            sections.put("usage",metric(()->aggregate("""
                select count(*) requests,count(*) filter(where success) successes,count(*) filter(where not success) failures,
                  count(*) filter(where fallback_used) fallbacks,
                  percentile_cont(0.5) within group(order by latency_ms) p50_ms,
                  percentile_cont(0.95) within group(order by latency_ms) p95_ms,
                  sum(input_tokens) filter(where input_tokens>0) positive_input_tokens,
                  sum(output_tokens) filter(where output_tokens>0) positive_output_tokens,
                  count(*) filter(where input_tokens<=0) input_tokens_not_proven,
                  count(*) filter(where output_tokens<=0) output_tokens_not_proven,
                  count(estimated_cost) cost_value_recorded,count(*)-count(estimated_cost) cost_value_missing
                from ai_usage_event where observed_at>=? and observed_at<? and (?='' or upper(agent_code)=?) and (?='' or model_code=?)
                """,start,end,agentFilter,model)));
            access.recheck();sections.put("attempts",metric(()->aggregate("""
                select count(*) attempts,count(*) filter(where route_kind='PRIMARY') primary_attempts,
                  count(*) filter(where route_kind='DEFAULT') default_attempts,count(*) filter(where route_kind='CANARY') canary_attempts,
                  count(*) filter(where route_kind='FALLBACK') fallback_attempts,
                  count(*) filter(where fallback_used) fallback_flagged,
                  count(*) filter(where route_kind not in ('PRIMARY','DEFAULT','CANARY','FALLBACK')) other_attempts
                from ai_interaction_model_attempt where started_at>=? and started_at<? and (?='' or upper(agent_code)=?) and (?='' or model_code=?)
                """,start,end,agentFilter,model)));
            access.recheck();sections.put("workflow",access.has("AGENT_USE")?metric(()->counts("select count(*) executions,count(*) filter(where status='RUNNING') running,count(*) filter(where status='APPROVAL_REQUIRED') approval_required from intelligence_workflow_execution where started_at>=? and started_at<?",start,end)):denied());
            access.recheck();sections.put("knowledge",access.has("USER_MANAGE")?metric(()->counts("select count(*) releases,count(*) filter(where status='PUBLISHED') published from knowledge_release",null,null)):denied());
            access.recheck();sections.put("memory",access.has("USER_MANAGE","AGENT_USE")?metric(()->counts("select count(*) filter(where memory_enabled_since is not null) opted_in from agent_conversation",null,null)):denied());
            access.recheck();sections.put("documentReview",access.has("CASE_READ","DOCUMENT_READ")?metric(()->counts("select count(*) filter(where status='REVIEW_REQUIRED') review_required,count(*) filter(where status='QUEUED') queued,count(*) filter(where status='RUNNING') running from case_document_intelligence_job",null,null)):denied());
            access.recheck();
            Map<String,Boolean> flags=new LinkedHashMap<>();for(String key:List.of("sakhtyar.ai.rag.admin-retrieval-enabled","sakhtyar.ai.memory.enabled","sakhtyar.ai.document.enabled","sakhtyar.ai.document.public-intake-enabled","sakhtyar.ai.mcp.local-server-enabled","sakhtyar.ai.copilot.enabled","app.intelligence.parallel.enabled","sakhtyar.ai.tools.selection-enabled","sakhtyar.ai.control-plane.live-playground-enabled"))flags.put(key,env.getProperty(key,Boolean.class,false));
            var tools=Arrays.stream(ToolSpec.values()).map(ToolSpec::descriptor).toList();
            var components=registry.descriptors().stream().filter(d->registry.find(d.id()).map(c->access.authorities().containsAll(c.requiredAuthorities())).orElse(false)).toList();
            access.recheck();return noStore(new Overview(end,hours,agentFilter,model,sections,flags,tools,components));
        }finally{permits.release();}
    }
    @GetMapping("/export") public ResponseEntity<Overview> export(@RequestParam(defaultValue="24") int hours,@RequestParam(defaultValue="") String agent,@RequestParam(defaultValue="") String model){
        var access=ControlPlaneAdmission.capture();if(!access.has("AUDIT_READ"))throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        var result=overview(hours,agent,model);access.recheck();audit.record("AI_CONTROL",UUID.randomUUID(),"METADATA_EXPORT",Map.of("source","ai11-control","readOnly",true,"status","SUCCESS"));access.recheck();return result;
    }
    private Map<String,Object> aggregate(String sql,Instant start,Instant end,String agent,String model){
        return jdbc.query(sql,ps->{ps.setQueryTimeout(5);ps.setTimestamp(1,Timestamp.from(start));ps.setTimestamp(2,Timestamp.from(end));ps.setString(3,agent);ps.setString(4,agent);ps.setString(5,model);ps.setString(6,model);},rs->{if(!rs.next())throw new IllegalStateException("AI_CONTROL_METRIC_MISSING");return scalarRow(rs);});
    }
    private Map<String,Object> counts(String sql,Instant start,Instant end){
        return jdbc.query(sql,ps->{ps.setQueryTimeout(5);if(start!=null){ps.setTimestamp(1,Timestamp.from(start));ps.setTimestamp(2,Timestamp.from(end));}},rs->{if(!rs.next())throw new IllegalStateException("AI_CONTROL_METRIC_MISSING");return scalarRow(rs);});
    }
    private static Map<String,Object> scalarRow(java.sql.ResultSet rs)throws java.sql.SQLException{
        Map<String,Object> out=new LinkedHashMap<>();var md=rs.getMetaData();for(int i=1;i<=md.getColumnCount();i++){Object v=rs.getObject(i);if(v!=null&&!(v instanceof Number))throw new IllegalStateException("AI_CONTROL_METRIC_INVALID");out.put(md.getColumnLabel(i),v==null?null:v.toString());}return Collections.unmodifiableMap(out);
    }
    private static Metric metric(java.util.function.Supplier<Map<String,Object>> query){try{return new Metric("AVAILABLE",query.get());}catch(DataAccessException|IllegalStateException ex){return new Metric("UNAVAILABLE",Map.of());}}
    private static Metric denied(){return new Metric("NOT_AUTHORIZED",Map.of());}
    public record DryRun(String status,List<List<WorkflowDefinition.Step>> levels,boolean executionPerformed){}
    @PostMapping("/workflow-preview") public ResponseEntity<DryRun> preview(@RequestBody WorkflowDefinition definition){
        var access=ControlPlaneAdmission.capture();if(!access.has("AGENT_USE"))throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        try{var levels=validator.levels(definition);WorkflowExecutionPolicy.validateContracts(definition,registry);
            for(var step:definition.steps()){if(step.componentVersion()==null)throw new IllegalArgumentException("WORKFLOW_VERSION_REQUIRED");var component=registry.find(step.componentId()).orElseThrow();if(!access.authorities().containsAll(component.requiredAuthorities()))throw new ResponseStatusException(HttpStatus.FORBIDDEN);}
            access.recheck();return noStore(new DryRun("TOPOLOGY_VALIDATED",levels,false));
        }catch(IllegalArgumentException ex){throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"WORKFLOW_PREVIEW_INVALID");}
    }
    private static ResponseStatusException invalid(){return new ResponseStatusException(HttpStatus.BAD_REQUEST,"AI_CONTROL_FILTER_INVALID");}
    private static <T> ResponseEntity<T> noStore(T value){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(value);}
}
