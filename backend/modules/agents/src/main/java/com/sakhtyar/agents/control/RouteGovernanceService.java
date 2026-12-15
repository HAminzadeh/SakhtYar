package com.sakhtyar.agents.control;

import com.sakhtyar.agents.core.AgentRegistry;
import com.sakhtyar.agents.provider.AiRoutingPolicy;
import com.sakhtyar.audit.application.AuditService;
import java.net.URI;
import java.time.Clock;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import static com.sakhtyar.agents.control.RouteChangeRules.*;

/** Existing V75 row stamp and trigger remain the single persistence authority. */
@Service
public class RouteGovernanceService {
    private final JdbcTemplate jdbc; private final AuditService audit; private final AgentRegistry agents;
    private final Signer signer=new Signer(Clock.systemUTC());
    public RouteGovernanceService(JdbcTemplate jdbc,AuditService audit,AgentRegistry agents){this.jdbc=jdbc;this.audit=audit;this.agents=agents;}
    public record Snapshot(Stamp stamp,Config config){}
    public record Change(Stamp expected,Config config,Receipt receipt,boolean confirmed,String action){}
    public record Preview(Snapshot before,Config proposed,Receipt receipt,String action){}
    public record Result(Snapshot current,Preview undo){}
    private static final String COLUMNS="id,revision,agent_code,primary_provider_id,primary_model_id,fallback_provider_id,fallback_model_id,canary_provider_id,canary_model_id,canary_weight_percent,routing_strategy,timeout_seconds,max_retries,require_json,require_tools,require_vision,local_only,max_cost_per_request,max_latency_ms,enabled";
    @Transactional(readOnly=true,timeout=5)
    public Preview preview(Stamp expected,Config config){
        var admission=ControlPlaneAdmission.capture();validate(config);var before=read(config.agentCode(),false);check(expected,before);
        admission.recheck();return new Preview(before,config,signer.issue(admission.receiptSubject(),expected,config,"CHANGE"),"CHANGE");
    }
    @Transactional(timeout=8)
    public Result apply(Change change){
        var admission=ControlPlaneAdmission.capture();
        if(change==null||!change.confirmed()||change.expected()==null||change.config()==null||!Set.of("CHANGE","UNDO").contains(Objects.toString(change.action(),"")))throw bad();
        Config config=change.config();validate(config);
        if(!signer.verify(admission.receiptSubject(),change.expected(),config,change.action(),change.receipt()))throw conflict("AI_ROUTE_REVIEW_EXPIRED_OR_CHANGED");
        // Serializes case-insensitive create/update; SELECT/INSERT/UPDATE grants already reviewed in V75.
        jdbc.execute("lock table ai_agent_route in share row exclusive mode");
        Snapshot before=read(config.agentCode(),true);check(change.expected(),before);
        // Repeat catalog validation while transaction is active; row share locks prevent concurrent provider/model edits.
        validateTargets(config,true);admission.recheck();
        if(!signer.consume(admission.receiptSubject(),change.expected(),config,change.action(),change.receipt()))throw conflict("AI_ROUTE_REVIEW_EXPIRED_OR_CHANGED");
        UUID id=before.stamp().routeId();
        if(id==null){id=UUID.randomUUID();jdbc.update("""
            insert into ai_agent_route(id,agent_code,primary_provider_id,primary_model_id,fallback_provider_id,fallback_model_id,
              canary_provider_id,canary_model_id,canary_weight_percent,routing_strategy,timeout_seconds,max_retries,
              require_json,require_tools,require_vision,local_only,max_cost_per_request,max_latency_ms,enabled,updated_at)
            values(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,now())
            """,insertArgs(id,config));
        }else{
            // Preserve legacy stored agent-code case; the runtime lookup is case-insensitive.
            Object[] fields=fields(config);Object[] args=Arrays.copyOf(fields,fields.length+2);args[fields.length]=id;args[fields.length+1]=change.expected().revision();
            int n=jdbc.update("""
              update ai_agent_route set primary_provider_id=?,primary_model_id=?,fallback_provider_id=?,fallback_model_id=?,
                canary_provider_id=?,canary_model_id=?,canary_weight_percent=?,routing_strategy=?,timeout_seconds=?,max_retries=?,
                require_json=?,require_tools=?,require_vision=?,local_only=?,max_cost_per_request=?,max_latency_ms=?,enabled=?,updated_at=now()
              where id=? and revision=?
              """,args);if(n!=1)throw conflict("AI_ROUTE_REVISION_CONFLICT");
        }
        Snapshot after=read(config.agentCode(),true);
        if(!Objects.equals(id,after.stamp().routeId())||after.stamp().revision()!=change.expected().revision()+1||!config.equals(after.config()))throw conflict("AI_ROUTE_POSTIMAGE_MISMATCH");
        admission.recheck();audit.record("AI_ROUTE",id,"UNDO".equals(change.action())?"ROUTE_RESTORE":"ROUTE_CHANGE",Map.of("source","ai11-control","revision",after.stamp().revision(),"status","SUCCESS"));
        admission.recheck();
        // A new route cannot be deleted by runtime. An old unsafe configuration is not offered for restore.
        Preview undo=null;
        if(before.config()!=null){try{before.config().validate();undo=new Preview(after,before.config(),signer.issue(admission.receiptSubject(),after.stamp(),before.config(),"UNDO"),"UNDO");}catch(IllegalArgumentException ignored){/* prior route violates current policy */}}
        return new Result(after,undo);
    }
    private void validate(Config c){
        try{if(c==null)throw new IllegalArgumentException();c.validate();}catch(IllegalArgumentException ex){throw bad();}
        if(agents.availableTypes().stream().noneMatch(a->a.name().equals(c.agentCode())))throw bad();
        validateTargets(c,false);
    }
    private void validateTargets(Config c,boolean lock){
        target(c.primaryProviderId(),c.primaryModelId(),lock);target(c.fallbackProviderId(),c.fallbackModelId(),lock);target(c.canaryProviderId(),c.canaryModelId(),lock);
    }
    private void target(UUID provider,UUID model,boolean lock){
        if(provider==null)return;
        var p=jdbc.queryForList("select environment,base_url from ai_provider where id=?"+(lock?" for share":""),provider);
        if(p.size()!=1||!"LOCAL".equals(p.getFirst().get("environment")))throw bad();
        Object url=p.getFirst().get("base_url");
        try{if(url!=null&&!AiRoutingPolicy.loopback(URI.create(url.toString())))throw bad();}catch(IllegalArgumentException ex){throw bad();}
        if(model!=null&&jdbc.queryForList("select id from ai_model where id=? and provider_id=?"+(lock?" for share":""),model,provider).size()!=1)throw bad();
    }
    private Snapshot read(String agent,boolean lock){
        List<Snapshot> rows=jdbc.query("select "+COLUMNS+" from ai_agent_route where upper(agent_code)=?"+(lock?" for update":""),(r,n)->map(r),agent);
        if(rows.size()>1)throw conflict("AI_ROUTE_AMBIGUOUS");return rows.isEmpty()?new Snapshot(new Stamp(null,0),null):rows.getFirst();
    }
    private static Snapshot map(ResultSet r)throws SQLException{
        return new Snapshot(new Stamp(r.getObject("id",UUID.class),r.getLong("revision")),new Config(r.getString("agent_code"),
            r.getObject("primary_provider_id",UUID.class),r.getObject("primary_model_id",UUID.class),r.getObject("fallback_provider_id",UUID.class),r.getObject("fallback_model_id",UUID.class),r.getObject("canary_provider_id",UUID.class),r.getObject("canary_model_id",UUID.class),r.getInt("canary_weight_percent"),r.getString("routing_strategy"),r.getInt("timeout_seconds"),r.getInt("max_retries"),r.getBoolean("require_json"),r.getBoolean("require_tools"),r.getBoolean("require_vision"),r.getBoolean("local_only"),cost(r),r.getObject("max_latency_ms",Long.class),r.getBoolean("enabled")));
    }
    private static String cost(ResultSet r)throws SQLException{var v=r.getBigDecimal("max_cost_per_request");return v==null?null:v.toPlainString();}
    private static Object[] fields(Config c){return new Object[]{c.primaryProviderId(),c.primaryModelId(),c.fallbackProviderId(),c.fallbackModelId(),c.canaryProviderId(),c.canaryModelId(),c.canaryWeightPercent(),c.routingStrategy(),c.timeoutSeconds(),c.maxRetries(),c.requireJson(),c.requireTools(),c.requireVision(),c.localOnly(),c.maxCostPerRequest()==null?null:new java.math.BigDecimal(c.maxCostPerRequest()),c.maxLatencyMs(),c.enabled()};}
    private static Object[] insertArgs(UUID id,Config c){Object[] f=fields(c);Object[] out=new Object[f.length+2];out[0]=id;out[1]=c.agentCode();System.arraycopy(f,0,out,2,f.length);return out;}
    private static void check(Stamp expected,Snapshot current){if(!matches(expected,current.stamp()))throw conflict("AI_ROUTE_REVISION_CONFLICT");}
    private static ResponseStatusException bad(){return new ResponseStatusException(HttpStatus.BAD_REQUEST,"AI_ROUTE_CONFIG_INVALID");}
    private static ResponseStatusException conflict(String code){return new ResponseStatusException(HttpStatus.CONFLICT,code);}
}
