package com.sakhtyar.airuntime.mcp;

import com.sun.net.httpserver.HttpServer;
import java.net.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static com.sakhtyar.airuntime.mcp.McpContract.*;

class Ai09McpJsonWireTest {
    private final McpJsonCodec codec=new McpJsonCodec();
    @Test void jsonDuplicateAndTrailingRejected(){
        assertThrows(Failure.class,()->codec.decode("{\"id\":1,\"id\":2}".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        assertThrows(Failure.class,()->codec.decode("{} {}".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }
    @Test void malformedUtf8Rejected(){assertThrows(Failure.class,()->codec.decode(new byte[]{(byte)0xc3,0x28}));}
    @Test void tooDeepAndOversizeRejected(){
        assertThrows(Failure.class,()->codec.decode(("{\"a\":"+"[".repeat(20)+"0"+"]".repeat(20)+"}").getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        assertThrows(Failure.class,()->codec.decode(new byte[MAX_BYTES+1]));
    }
    @Test void mapsOnlyReviewedToolSpecification(){
        var spec=McpToolSpecificationAdapter.reviewed(descriptor());assertEquals(TOOL,spec.name());assertEquals(false,spec.parameters().additionalProperties());
        assertThrows(Failure.class,()->McpToolSpecificationAdapter.reviewed(new Descriptor(TOOL,"untrusted",INPUT_SCHEMA,OUTPUT_SCHEMA,true)));
    }
    @Test void actualJsonRpcLoopbackHandshakeDiscoveryAndCall() throws Exception {
        var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        String token="fixture-"+"a".repeat(64);var dispatcher=new LocalMcpServer();
        server.createContext("/mcp",e->{try{
            if(!("Bearer "+token).equals(e.getRequestHeaders().getFirst("Authorization"))){e.sendResponseHeaders(401,-1);return;}
            Map<?,?> req=codec.decode(e.getRequestBody().readNBytes(MAX_BYTES+1));
            if(!"initialize".equals(req.get("method"))&&!VERSION.equals(e.getRequestHeaders().getFirst("MCP-Protocol-Version"))){e.sendResponseHeaders(400,-1);return;}
            var response=dispatcher.dispatch(req,()->{});if(response.isEmpty()){e.sendResponseHeaders(202,-1);return;}
            byte[] b=codec.encode(response);e.getResponseHeaders().add("Content-Type","application/json");e.sendResponseHeaders(200,b.length);e.getResponseBody().write(b);
        }finally{e.close();}});server.start();
        URI uri=URI.create("http://127.0.0.1:"+server.getAddress().getPort()+"/mcp");UUID caseId=UUID.randomUUID();
        var binding=new McpAdmission.Binding("fixture",caseId,McpAdmission.Scope.LOCAL_FIXTURE,McpAdmission.Workspace.PRODUCT,Instant.now().plusSeconds(30));
        try(var client=McpLocalFixtureFactory.open(()->binding,new ConnectorBudget(System::nanoTime),uri,uri,token,Duration.ofSeconds(3),(e,f,t)->{})){
            assertEquals(TOOL,client.catalog().getFirst().name());assertEquals(Status.LOCAL_ONLY,client.call(caseId,TOOL,Map.of()).status());
        }finally{server.stop(0);}
    }
}
