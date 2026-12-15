package com.sakhtyar.airuntime.mcp;

import java.util.*;
import static com.sakhtyar.airuntime.mcp.McpContract.*;

/** Stateless JSON-only MCP subset. Each request independently admitted; no data/service discovery. */
public final class LocalMcpServer {
    public Map<String,Object> dispatch(Map<?,?> request,Runnable admission){
        Objects.requireNonNull(admission).run();
        if(!"2.0".equals(request.get("jsonrpc")))throw fail(Code.INVALID_ARGUMENTS);
        Object method=request.get("method");
        if("notifications/initialized".equals(method)){exact(request,"jsonrpc","method");admission.run();return Map.of();}
        exact(request,"jsonrpc","id","method","params");
        if(!(request.get("id") instanceof Integer id)||id<1)throw fail(Code.INVALID_ARGUMENTS);
        Map<?,?> p=object(request.get("params"));Map<String,Object> result;
        if("initialize".equals(method)){
            exact(p,"protocolVersion","capabilities","clientInfo");if(!VERSION.equals(p.get("protocolVersion")))throw fail(Code.VERSION_MISMATCH);
            if(!Map.of().equals(p.get("capabilities")))throw fail(Code.INVALID_ARGUMENTS);
            Map<?,?> info=object(p.get("clientInfo"));exact(info,"name","version");
            if(!"sakhtyar-local-mcp".equals(info.get("name"))||!"1.0".equals(info.get("version")))throw fail(Code.DENIED);
            result=Map.of("protocolVersion",VERSION,"capabilities",Map.of("tools",Map.of("listChanged",false)),"serverInfo",Map.of("name","sakhtyar-local-mcp","version","1.0"));
        }else if("tools/list".equals(method)){
            exact(p);result=Map.of("tools",List.of(toolDefinition()));
        }else if("tools/call".equals(method)){
            exact(p,"name","arguments");if(!(p.get("name") instanceof String name))throw fail(Code.INVALID_ARGUMENTS);
            requireTool(name,object(p.get("arguments")));
            result=Map.of("content",List.of(),"structuredContent",Map.of("status",Status.LOCAL_ONLY.name()),"isError",false);
        }else throw fail(Code.UNKNOWN_TOOL);
        admission.run();return Map.of("jsonrpc","2.0","id",id,"result",result);
    }
}
