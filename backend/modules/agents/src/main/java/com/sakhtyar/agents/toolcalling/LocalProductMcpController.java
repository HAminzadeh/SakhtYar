package com.sakhtyar.agents.toolcalling;

import com.sakhtyar.agents.core.AgentType;
import com.sakhtyar.airuntime.mcp.*;
import com.sakhtyar.audit.application.AuditService;
import org.springframework.beans.factory.annotation.Value;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static com.sakhtyar.airuntime.mcp.McpContract.*;

/** Local authenticated product capability probe, not an external data export endpoint. */
@RestController
@Profile("local & !production & !server & !worker & !agent & !collector & !test")
@ConditionalOnProperty(name="sakhtyar.ai.mcp.local-server-enabled",havingValue="true")
@RequestMapping("/api/v1/agents/tools/cases/{caseId}/mcp")
public final class LocalProductMcpController {
    private final CaseToolService tools;
    private final AuditService audit;
    private final LocalMcpServer server=new LocalMcpServer();
    private final McpJsonCodec codec=new McpJsonCodec();
    private final ConnectorBudget budget=new ConnectorBudget(System::nanoTime);
    public LocalProductMcpController(CaseToolService tools,AuditService audit,@Value("${server.address:}") String serverAddress){
        this.tools=Objects.requireNonNull(tools);this.audit=Objects.requireNonNull(audit);
        if(!"127.0.0.1".equals(serverAddress))throw new IllegalStateException("MCP_LOOPBACK_BIND_REQUIRED");
    }
    static void requireLocal(HttpServletRequest request){
        String host=request.getHeader("Host");
        // No forwarded/trusted-proxy deployment; any browser Origin is deliberately refused.
        if(!"127.0.0.1".equals(request.getRemoteAddr())||!"127.0.0.1".equals(request.getLocalAddr())||host==null||!host.matches("127\\.0\\.0\\.1(?::[0-9]{1,5})?")||request.getHeader("Origin")!=null||request.getHeader("Forwarded")!=null||request.getHeader("X-Forwarded-For")!=null||request.getHeader("X-Forwarded-Host")!=null||request.getHeader("X-Forwarded-Proto")!=null)throw new ResponseStatusException(HttpStatus.FORBIDDEN,"MCP local admission denied.");
    }
    private List<ToolSpec.Descriptor> admit(UUID caseId){
        // Reuse the same REAL case, actor, task and permission guard used by AI-05, without reading any domain payload.
        try{return tools.catalog(caseId,AgentType.RESEARCH,null);}catch(SecurityException ex){throw new ResponseStatusException(HttpStatus.FORBIDDEN,"MCP access denied.");}
    }
    @GetMapping public ResponseEntity<Void> get(@PathVariable UUID caseId,HttpServletRequest request){requireLocal(request);admit(caseId);return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED).cacheControl(CacheControl.noStore()).build();}
    @GetMapping("/health") public ResponseEntity<Map<String,Object>> health(@PathVariable UUID caseId,HttpServletRequest request){
        requireLocal(request);var allowed=admit(caseId);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("protocolVersion",VERSION,"status","LOCAL_ONLY","externalOutboundEnabled",false,"budget",budget.health(),"existingAuthorizedReadToolIds",allowed.stream().map(ToolSpec.Descriptor::id).toList()));
    }
    private void audit(UUID correlation,String event,String status){
        try{audit.record("AGENT_TOOL",correlation,"MCP_LOCAL_"+event,Map.of("source","local-mcp","readOnly",true,"status",status));}
        catch(RuntimeException e){throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"MCP audit unavailable.");}
    }
    @PostMapping public ResponseEntity<byte[]> post(@PathVariable UUID caseId,HttpServletRequest request) throws IOException {
        requireLocal(request);admit(caseId);
        String media=request.getContentType();if(media==null||!media.split(";",2)[0].strip().equalsIgnoreCase("application/json"))throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
        if(request.getHeader("Content-Encoding")!=null||request.getHeader("Mcp-Session-Id")!=null||request.getContentLengthLong()>MAX_BYTES)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"MCP request invalid.");
        try{budget.begin();}catch(Failure ex){throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,"MCP rate limited.");}
        boolean success=false;UUID correlation=UUID.randomUUID();
        try{
            audit(correlation,"START","STARTED");
            Map<?,?> body=codec.decode(request.getInputStream().readNBytes(MAX_BYTES+1));
            if(!"initialize".equals(body.get("method"))&&!VERSION.equals(request.getHeader("MCP-Protocol-Version")))throw fail(Code.VERSION_MISMATCH);
            Map<String,Object> result=server.dispatch(body,()->admit(caseId));
            byte[] output=result.isEmpty()?new byte[0]:codec.encode(result);
            admit(caseId);audit(correlation,"FINISH","SUCCESS");admit(caseId);success=true;
            if(result.isEmpty())return ResponseEntity.status(HttpStatus.ACCEPTED).cacheControl(CacheControl.noStore()).build();
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_JSON).body(output);
        }catch(Failure ex){admit(caseId);audit(correlation,"REJECTED",ex.code().name());throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"MCP request rejected: "+ex.code().name());}
        finally{budget.finish(success,false);}
    }
}
