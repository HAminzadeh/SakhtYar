package com.sakhtyar.agents.toolcalling;

import com.sakhtyar.agents.core.AgentType;
import com.sakhtyar.airuntime.mcp.*;
import com.sakhtyar.audit.application.AuditService;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static com.sakhtyar.airuntime.mcp.McpContract.*;

class Ai09LocalProductMcpTest {
    private final UUID caseId=UUID.randomUUID();
    private final McpJsonCodec codec=new McpJsonCodec();
    private MockHttpServletRequest request(Map<?,?> body){
        var r=new MockHttpServletRequest("POST","/mcp");r.setRemoteAddr("127.0.0.1");r.setLocalAddr("127.0.0.1");r.addHeader("Host","127.0.0.1:8080");r.setContentType("application/json");r.addHeader("MCP-Protocol-Version",VERSION);r.setContent(codec.encode(body));return r;
    }
    @Test void localProbeUsesCaseToolAdmissionButNoDomainRead() throws Exception {
        var tools=mock(CaseToolService.class);var controller=new LocalProductMcpController(tools,mock(AuditService.class),"127.0.0.1");
        var response=controller.post(caseId,request(McpContract.request(1,"tools/call",Map.of("name",TOOL,"arguments",Map.of()))));
        assertEquals(200,response.getStatusCode().value());assertEquals(Status.LOCAL_ONLY,validateCall(result(codec.decode(response.getBody()),1)));
        verify(tools,atLeast(2)).catalog(caseId,AgentType.RESEARCH,null);verifyNoMoreInteractions(tools);
    }
    @Test void revokedCaseDeniedBeforeResponse(){var tools=mock(CaseToolService.class);when(tools.catalog(caseId,AgentType.RESEARCH,null)).thenThrow(new SecurityException("private"));var c=new LocalProductMcpController(tools,mock(AuditService.class),"127.0.0.1");assertEquals(403,assertThrows(ResponseStatusException.class,()->c.post(caseId,request(initialize(1)))).getStatusCode().value());}
    @Test void remoteOriginAndProxyDenied(){var tools=mock(CaseToolService.class);var c=new LocalProductMcpController(tools,mock(AuditService.class),"127.0.0.1");var r=request(initialize(1));r.setRemoteAddr("192.0.2.1");assertThrows(ResponseStatusException.class,()->c.post(caseId,r));var origin=request(initialize(1));origin.addHeader("Origin","https://example.invalid");assertThrows(ResponseStatusException.class,()->c.post(caseId,origin));var proxy=request(initialize(1));proxy.addHeader("X-Forwarded-For","127.0.0.1");assertThrows(ResponseStatusException.class,()->c.post(caseId,proxy));verifyNoInteractions(tools);}
    @Test void bindAndAuditFailClosed(){
        var tools=mock(CaseToolService.class);var audit=mock(AuditService.class);
        assertThrows(IllegalStateException.class,()->new LocalProductMcpController(tools,audit,"0.0.0.0"));
        doThrow(new IllegalStateException("private-secret")).when(audit).record(anyString(),any(UUID.class),anyString(),anyMap());
        var c=new LocalProductMcpController(tools,audit,"127.0.0.1");assertEquals(503,assertThrows(ResponseStatusException.class,()->c.post(caseId,request(initialize(1)))).getStatusCode().value());
    }
    @Test void healthShowsOnlyAuthorizedCatalogAndNoEgress(){
        var tools=mock(CaseToolService.class);when(tools.catalog(caseId,AgentType.RESEARCH,null)).thenReturn(List.of(ToolSpec.CASE_SUMMARY.descriptor()));
        var c=new LocalProductMcpController(tools,mock(AuditService.class),"127.0.0.1");var response=c.health(caseId,request(initialize(1)));
        assertEquals(false,response.getBody().get("externalOutboundEnabled"));assertEquals(List.of("case-summary"),response.getBody().get("existingAuthorizedReadToolIds"));
    }
    @Test void writeAndExtraArgumentsDenied(){var c=new LocalProductMcpController(mock(CaseToolService.class),mock(AuditService.class),"127.0.0.1");assertThrows(ResponseStatusException.class,()->c.post(caseId,request(McpContract.request(1,"tools/call",Map.of("name","write-case","arguments",Map.of())))));assertThrows(ResponseStatusException.class,()->c.post(caseId,request(McpContract.request(2,"tools/call",Map.of("name",TOOL,"arguments",Map.of("caseId",caseId.toString()))))));}
}
