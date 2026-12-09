package com.sakhtyar.agents.provider;

import java.math.BigDecimal;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import static com.sakhtyar.agents.provider.AiRoutingPolicy.*;

/** Reads the EXISTING admin catalogue. No new schema or independent registry. */
final class AiRoutingCatalog {
    private final JdbcTemplate jdbc;
    AiRoutingCatalog(JdbcTemplate jdbc) { this.jdbc = jdbc; }
    Optional<Route> route(String agent) {
        var rows = jdbc.queryForList("""
                select r.id route_id,r.revision,r.enabled,r.routing_strategy,r.timeout_seconds,r.max_latency_ms,r.max_cost_per_request,
                       r.require_json,r.require_tools,r.require_vision,r.local_only,r.canary_weight_percent,
                       pp.code primary_provider,r.primary_model_id,fp.code fallback_provider,r.fallback_model_id,
                       cp.code canary_provider,r.canary_model_id
                  from ai_agent_route r
                  left join ai_provider pp on pp.id=r.primary_provider_id
                  left join ai_provider fp on fp.id=r.fallback_provider_id
                  left join ai_provider cp on cp.id=r.canary_provider_id
                 where upper(r.agent_code)=upper(?)
                """, agent);
        if (rows.isEmpty()) return Optional.empty();
        if (rows.size()!=1) throw new IllegalStateException("AI_AMBIGUOUS_ROUTE");
        var r=rows.getFirst();
        UUID routeId=(UUID)r.get("route_id");
        long revision=number(r,"revision",0);
        if(routeId==null || revision<1) throw new IllegalStateException("AI_ROUTE_REVISION_REQUIRED");
        if (!Boolean.TRUE.equals(r.get("enabled"))) return Optional.of(new Route(false,"PRIMARY_FALLBACK",null,null,null,0,DEFAULT_DEADLINE_MS,false,false,false,true,null,routeId,revision));
        long seconds=number(r,"timeout_seconds",180);
        if(seconds<1 || seconds>300) throw new IllegalStateException("AI_INVALID_ROUTE_TIMEOUT");
        long latency=number(r,"max_latency_ms",MAX_DEADLINE_MS);
        if(latency<1) throw new IllegalStateException("AI_INVALID_ROUTE_LATENCY");
        return Optional.of(new Route(true, string(r,"routing_strategy"), target(r,"primary",Kind.PRIMARY),
                target(r,"fallback",Kind.FALLBACK),target(r,"canary",Kind.CANARY),
                Math.toIntExact(number(r,"canary_weight_percent",0)), Math.min(seconds*1000L,latency),
                flag(r,"require_json"),flag(r,"require_tools"),flag(r,"require_vision"),flag(r,"local_only"),decimal(r,"max_cost_per_request"),routeId,revision));
    }
    Optional<CatalogModel> model(Target target, String runtimeModel) {
        var rows=jdbc.queryForList("""
                select p.id provider_id,p.enabled provider_enabled,p.lifecycle_status,p.environment,p.base_url,
                       m.id model_id,m.provider_model_id,m.enabled model_enabled,m.context_window,m.max_output_tokens,
                       m.supports_json,m.supports_tools,m.supports_vision
                  from ai_provider p left join ai_model m on m.provider_id=p.id and m.provider_model_id=?
                 where lower(p.code)=lower(?)
                """,runtimeModel,target.provider().trim());
        if(rows.stream().map(r->r.get("provider_id")).distinct().count()>1) throw new IllegalStateException("AI_AMBIGUOUS_PROVIDER");
        var matching=rows.stream().filter(r->r.get("model_id")!=null && (target.modelId()==null || target.modelId().equals(r.get("model_id")))).toList();
        if(matching.isEmpty()) return Optional.empty();
        if(matching.size()!=1) throw new IllegalStateException("AI_AMBIGUOUS_MODEL");
        var r=matching.getFirst();
        return Optional.of(new CatalogModel((UUID)r.get("model_id"),string(r,"provider_model_id"),flag(r,"provider_enabled"),flag(r,"model_enabled"),
                string(r,"lifecycle_status"),string(r,"environment"),string(r,"base_url"),integer(r,"context_window"),integer(r,"max_output_tokens"),
                flag(r,"supports_json"),flag(r,"supports_tools"),flag(r,"supports_vision")));
    }
    private static Target target(Map<String,Object> r,String key,Kind kind) {
        String p=string(r,key+"_provider"); UUID id=(UUID)r.get(key+"_model_id");
        if(p==null && id!=null) throw new IllegalStateException("AI_MODEL_WITHOUT_PROVIDER");
        return p==null?null:new Target(p,id,kind);
    }
    private static String string(Map<String,Object> r,String k){Object v=r.get(k);return v==null?null:(String)v;}
    private static boolean flag(Map<String,Object> r,String k){return Boolean.TRUE.equals(r.get(k));}
    private static long number(Map<String,Object> r,String k,long fallback){Object v=r.get(k);return v==null?fallback:((Number)v).longValue();}
    private static Integer integer(Map<String,Object> r,String k){Object v=r.get(k);return v==null?null:Math.toIntExact(((Number)v).longValue());}
    private static BigDecimal decimal(Map<String,Object> r,String k){Object v=r.get(k);return v==null?null:new BigDecimal(v.toString());}
}
