package com.sakhtyar.agents.core;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/** No prompt, response, case, actor, free-form label or legacy result data in audit metadata. */
final class AgentAuditMetadata {
    private AgentAuditMetadata() {}
    static Map<String,Object> of(AgentResult result,long durationMs){
        var frame=Objects.requireNonNull(AgentTraceContext.current(),"AGENT_TRACE_REQUIRED");
        var data=new LinkedHashMap<String,Object>();
        data.put("schemaVersion",AgentContracts.SCHEMA_VERSION);
        data.put("status",result.status().name());
        data.put("scope","REAL");
        data.put("source","AGENT_BUS");
        data.put("durationMs",Math.max(0,durationMs));
        data.put("warningCount",result.warnings().size());
        data.put("missingFieldCount",result.missingFields().size());
        data.put("agentCorrelationId",frame.correlation());
        data.put("agentInvocationId",frame.invocation());
        if(frame.parent()!=null)data.put("parentAgentInvocationId",frame.parent());
        return Map.copyOf(data);
    }
}
