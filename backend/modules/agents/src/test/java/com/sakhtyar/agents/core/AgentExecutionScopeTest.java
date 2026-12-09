package com.sakhtyar.agents.core;

import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.junit.jupiter.api.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static com.sakhtyar.agents.core.AgentBoundaryFixture.*;

class AgentExecutionScopeTest {
    private final AgentBoundaryFixture f=new AgentBoundaryFixture();
    private final AtomicInteger calls=new AtomicInteger();
    private final SakhtyarAgent property=agent(AgentType.PROPERTY,(r,c)->{calls.incrementAndGet();return success(AgentType.PROPERTY,Map.of());});
    @BeforeEach void authorize(){auth("synthetic-actor","AGENT_USE");}
    @AfterEach void clear(){Thread.interrupted();SecurityContextHolder.clearContext();}
    @Test void anonymousDeniedBeforeAccess(){SecurityContextHolder.clearContext();assertThrows(SecurityException.class,()->f.bus(property).invoke(AgentType.PROPERTY,f.request));assertEquals(0,calls.get());verifyNoInteractions(f.cases,f.conversations,f.audit);}
    @Test void mixedTesterRoleDenied(){auth("synthetic-actor","ROLE_TESTER","ROLE_ADMIN","AGENT_USE");assertThrows(ResponseStatusException.class,()->f.bus(property).invoke(AgentType.PROPERTY,f.request));assertEquals(0,calls.get());verifyNoInteractions(f.cases,f.conversations,f.audit);}
    @Test void missingPermissionDenied(){auth("synthetic-actor","ROLE_USER");assertThrows(ResponseStatusException.class,()->f.bus(property).invoke(AgentType.PROPERTY,f.request));assertEquals(0,calls.get());verifyNoInteractions(f.cases,f.conversations,f.audit);}
    @Test void deniedCaseStopsBeforeAgent(){doThrow(new ResponseStatusException(HttpStatus.NOT_FOUND,"synthetic")).when(f.cases).requireRead(f.caseId);assertThrows(ResponseStatusException.class,()->f.bus(property).invoke(AgentType.PROPERTY,f.request));assertEquals(0,calls.get());verifyNoInteractions(f.conversations,f.audit);}
    @Test void deniedConversationStopsBeforeAgent(){doThrow(new ResponseStatusException(HttpStatus.NOT_FOUND,"synthetic")).when(f.conversations).requireConversation(f.conversationId,f.caseId);assertThrows(ResponseStatusException.class,()->f.bus(property).invoke(AgentType.PROPERTY,f.request));assertEquals(0,calls.get());verifyNoInteractions(f.audit);}
    @Test void identityReplacementRejectsResult(){var a=agent(AgentType.PROPERTY,(r,c)->{auth("synthetic-actor","AGENT_USE");return success(AgentType.PROPERTY,Map.of());});assertThrows(SecurityException.class,()->f.bus(a).invoke(AgentType.PROPERTY,f.request));verifyNoInteractions(f.audit);}
    @Test void caseRevocationRejectsResult(){var a=agent(AgentType.PROPERTY,(r,c)->{doThrow(new ResponseStatusException(HttpStatus.NOT_FOUND,"synthetic")).when(f.cases).requireRead(f.caseId);return success(AgentType.PROPERTY,Map.of());});assertThrows(ResponseStatusException.class,()->f.bus(a).invoke(AgentType.PROPERTY,f.request));verifyNoInteractions(f.audit);}
    @Test void crossCaseContextReuseDenied(){var b=f.bus(property);var c=b.newExecutionContext();c.call(AgentType.PROPERTY,f.request);var other=new AgentRequest(f.request.requestId(),f.conversationId,UUID.randomUUID(),f.request.message(),Map.of());assertThrows(SecurityException.class,()->c.call(AgentType.PROPERTY,other));assertEquals(1,calls.get());}
    @Test void crossConversationContextReuseDenied(){var b=f.bus(property);var c=b.newExecutionContext();c.call(AgentType.PROPERTY,f.request);var other=new AgentRequest(f.request.requestId(),UUID.randomUUID(),f.caseId,f.request.message(),Map.of());assertThrows(SecurityException.class,()->c.call(AgentType.PROPERTY,other));assertEquals(1,calls.get());}
    @Test void crossThreadDenied() throws Exception {var c=f.bus(property).newExecutionContext();c.call(AgentType.PROPERTY,f.request);try(var worker=Executors.newSingleThreadExecutor()){var failure=worker.submit(()->{auth("synthetic-actor","AGENT_USE");try{return assertThrows(SecurityException.class,()->c.resultOf(AgentType.PROPERTY));}finally{SecurityContextHolder.clearContext();}}).get(5,TimeUnit.SECONDS);assertNotNull(failure);}assertEquals(1,calls.get());}
    @Test void immutableInputAndChangedParametersInvalidateCache(){var list=new ArrayList<>(List.of("one"));var r=new AgentRequest(f.request.requestId(),f.conversationId,f.caseId,"synthetic",Map.of("nested",list));var snap=AgentInputSnapshot.copy(r);list.add("two");assertEquals(List.of("one"),snap.parameters().get("nested"));var check=agent(AgentType.FINANCIAL,(req,c)->{assertTrue(c.resultOf(AgentType.PROPERTY).isEmpty());return success(AgentType.FINANCIAL,Map.of());});var c=f.bus(property,check).newExecutionContext();c.call(AgentType.PROPERTY,snap);c.call(AgentType.FINANCIAL,snap.mergeMissingParameters(Map.of("landAreaM2",new BigDecimal("500.125"))));assertFalse(c.snapshot().containsKey(AgentType.PROPERTY));}
    @Test void changedExplicitInputDenied(){var c=f.bus(property).newExecutionContext();var first=f.request.mergeParameters(Map.of("x",1));c.call(AgentType.PROPERTY,first);assertThrows(SecurityException.class,()->c.call(AgentType.PROPERTY,first.mergeParameters(Map.of("x",2))));assertEquals(1,calls.get());}
    @Test void wrongAgentTypeRejectedBeforeAudit(){var a=agent(AgentType.PROPERTY,(r,c)->success(AgentType.FINANCIAL,Map.of()));assertThrows(IllegalStateException.class,()->f.bus(a).invoke(AgentType.PROPERTY,f.request));verifyNoInteractions(f.audit);}
    @Test void wrongCaseRejectedBeforeAudit(){var a=agent(AgentType.PROPERTY,(r,c)->success(AgentType.PROPERTY,Map.of("caseId",UUID.randomUUID())));assertThrows(SecurityException.class,()->f.bus(a).invoke(AgentType.PROPERTY,f.request));verifyNoInteractions(f.audit);}
    @Test void recursiveCallStoppedAndChildClosed(){var child=new AtomicReference<AgentExecutionContext>();var a=agent(AgentType.PROPERTY,(r,c)->{calls.incrementAndGet();child.set(c);return c.call(AgentType.PROPERTY,r);});assertEquals(AgentStatus.FAILED,f.bus(a).invoke(AgentType.PROPERTY,f.request).status());assertEquals(1,calls.get());assertThrows(SecurityException.class,()->child.get().snapshot());}
    @Test void callLimitStopsAdditionalWork(){var c=f.bus(property).newExecutionContext();for(int i=0;i<32;i++)c.call(AgentType.PROPERTY,f.request);assertThrows(IllegalStateException.class,()->c.call(AgentType.PROPERTY,f.request));assertEquals(32,calls.get());}
    @Test void interruptionStopsBeforeAgent(){Thread.currentThread().interrupt();assertThrows(CancellationException.class,()->f.bus(property).invoke(AgentType.PROPERTY,f.request));assertEquals(0,calls.get());verifyNoInteractions(f.cases,f.conversations,f.audit);}
    @Test void cyclicInputRejectedBeforeAdmission(){var m=new LinkedHashMap<String,Object>();m.put("self",m);var r=f.request.mergeParameters(Map.of("nested",m));assertThrows(IllegalArgumentException.class,()->f.bus(property).invoke(AgentType.PROPERTY,r));assertEquals(0,calls.get());verifyNoInteractions(f.cases,f.conversations,f.audit);}
}
