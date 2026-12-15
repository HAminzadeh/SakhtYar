package com.sakhtyar.airuntime.mcp;

import java.net.URI;
import java.time.Duration;
import java.util.Map;

/** Only local synthetic acceptance wire; never a production Spring bean. */
final class LocalMcpJsonWire implements McpClient.Wire {
    private final LocalMcpHttp http;
    private final McpJsonCodec codec=new McpJsonCodec();
     LocalMcpJsonWire(URI configured,URI requested,String fixtureToken,Duration timeout){http=new LocalMcpHttp(configured,requested,fixtureToken,timeout);}
    @Override public boolean network(){return true;}
    @Override public Map<?,?> exchange(Map<String,Object> request,boolean notification){
        byte[] response=http.post(codec.encode(request),notification,!"initialize".equals(request.get("method")));
        return notification?Map.of():codec.decode(response);
    }
    @Override public void close(){http.close();}
}
