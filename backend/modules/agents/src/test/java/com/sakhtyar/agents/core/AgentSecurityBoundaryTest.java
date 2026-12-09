package com.sakhtyar.agents.core;
import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static com.sakhtyar.agents.core.AgentBoundaryFixture.*;

class AgentSecurityBoundaryTest {
    private final AgentBoundaryFixture f=new AgentBoundaryFixture();
    private final AtomicInteger calls=new AtomicInteger();
    private final SakhtyarAgent property=agent(AgentType.PROPERTY,(r,c)->{calls.incrementAndGet();return success(AgentType.PROPERTY,r.parameters());});
    @BeforeEach void authorize(){auth("synthetic-actor","AGENT_USE");}
    @AfterEach void clear(){Thread.interrupted();SecurityContextHolder.clearContext();}
    @Test void revokedAccessPreventsCachedResultRead(){var ctx=f.bus(property).newExecutionContext();ctx.call(AgentType.PROPERTY,f.request);doThrow(new ResponseStatusException(HttpStatus.NOT_FOUND,"synthetic")).when(f.cases).requireRead(f.caseId);assertThrows(ResponseStatusException.class,()->ctx.resultOf(AgentType.PROPERTY));assertThrows(SecurityException.class,ctx::snapshot);assertEquals(1,calls.get());}
    @Test void cancelledContextCannotResume(){var ctx=f.bus(property).newExecutionContext();Thread.currentThread().interrupt();try{assertThrows(CancellationException.class,()->ctx.call(AgentType.PROPERTY,f.request));}finally{Thread.interrupted();}assertThrows(SecurityException.class,()->ctx.call(AgentType.PROPERTY,f.request));assertEquals(0,calls.get());verifyNoInteractions(f.audit);}
    @Test void validXmlStillRequiresRealAdmission(){var r=new AgentRequest(f.request.requestId(),f.conversationId,f.caseId,"",Map.of("landAreaM2",new BigDecimal("500")));UUID correlation=UUID.randomUUID();byte[] xml=PropertyXmlExchange.request(r,correlation);auth("synthetic-actor","ROLE_TESTER","ROLE_ADMIN");assertThrows(ResponseStatusException.class,()->f.bus(property).invokePropertyXml(xml,r,correlation));assertEquals(0,calls.get());verifyNoInteractions(f.cases,f.conversations,f.audit);}
    @Test void unapprovedInputReferenceCannotBecomeTrusted(){var r=f.request.mergeParameters(Map.of("approvalRef",UUID.randomUUID()));assertThrows(IllegalArgumentException.class,()->PropertyXmlExchange.request(new AgentRequest(r.requestId(),r.conversationId(),r.caseId(),"",r.parameters()),UUID.randomUUID()));assertEquals(0,calls.get());}
    @Test void oversizedAndNonfiniteLegacyValuesRejected(){assertThrows(IllegalArgumentException.class,()->AgentInputSnapshot.copy(f.request.mergeParameters(Map.of("amount",new BigDecimal("1E+10000")))));assertThrows(IllegalArgumentException.class,()->AgentInputSnapshot.copy(f.request.mergeParameters(Map.of("amount",Double.NaN))));assertThrows(IllegalArgumentException.class,()->AgentInputSnapshot.copy(f.request.mergeParameters(Map.of("text","x".repeat(262145)))));verifyNoInteractions(f.cases,f.conversations,f.audit);}
}
