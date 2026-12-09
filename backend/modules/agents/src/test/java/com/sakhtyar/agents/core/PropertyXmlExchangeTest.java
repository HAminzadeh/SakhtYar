package com.sakhtyar.agents.core;

import com.sakhtyar.agentcontracts.ContractXmlCodec;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
import org.springframework.security.core.context.SecurityContextHolder;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static com.sakhtyar.agents.core.AgentBoundaryFixture.*;

class PropertyXmlExchangeTest {
    private final AgentBoundaryFixture f=new AgentBoundaryFixture();
    private final UUID correlation=UUID.randomUUID();
    private final AgentRequest input=new AgentRequest(f.request.requestId(),f.conversationId,f.caseId,"",Map.of("landAreaM2",new BigDecimal("500.125"),"existingFloors",2));
    private final AtomicInteger calls=new AtomicInteger();
    private final SakhtyarAgent property=agent(AgentType.PROPERTY,(r,c)->{calls.incrementAndGet();return success(AgentType.PROPERTY,r.parameters());});
    @BeforeEach void authorize(){auth("synthetic-actor","AGENT_USE");}
    @AfterEach void clear(){SecurityContextHolder.clearContext();}
    private byte[] request(){return PropertyXmlExchange.request(input,correlation);}
    private byte[] change(byte[] b,String old,String n){return new String(b,StandardCharsets.UTF_8).replace(old,n).getBytes(StandardCharsets.UTF_8);}
    @Test void allTenDescriptorPairsResolve(){var agents=Arrays.stream(AgentType.values()).map(t->agent(t,(r,c)->success(t,Map.of()))).toList();var registry=new AgentRegistry(agents);assertEquals(10,registry.descriptors().size());for(var d:registry.descriptors()){assertEquals(AgentXmlDescriptors.require(d.type()).input().root().getLocalPart(),d.inputSchema().get("xmlRoot"));assertEquals(false,d.outputSchema().get("xmlActive"));}}
    @Test void validatedPropertyXmlCallsRealBusAndPreservesDecimal(){var result=f.bus(property).invokePropertyXml(request(),input,correlation);assertEquals(1,calls.get());assertEquals(new BigDecimal("500.125"),result.legacy().data().get("landAreaM2"));var decoded=ContractXmlCodec.decode(result.xml(),AgentXmlDescriptors.require(AgentType.PROPERTY).output());assertEquals("500.125",decoded.root().child("payload").child("landAreaM2").text());assertEquals(f.caseId,decoded.header().caseId());assertEquals(correlation,decoded.header().correlationId());}
    @Test void forgedHeaderStopsBeforeAccess(){var b=change(request(),f.caseId.toString(),UUID.randomUUID().toString());assertThrows(SecurityException.class,()->f.bus(property).invokePropertyXml(b,input,correlation));assertEquals(0,calls.get());verifyNoInteractions(f.cases,f.conversations,f.audit);}
    @Test void alteredValueStopsBeforeAccess(){var b=change(request(),"500.125","600.125");assertThrows(IllegalArgumentException.class,()->f.bus(property).invokePropertyXml(b,input,correlation));assertEquals(0,calls.get());verifyNoInteractions(f.cases,f.conversations,f.audit);}
    @Test void dtdRejectedBeforeAccess(){byte[] b="<?xml version=\"1.0\"?><!DOCTYPE x [<!ENTITY x SYSTEM \"file:///synthetic-sentinel\">]><x>&x;</x>".getBytes(StandardCharsets.UTF_8);assertThrows(IllegalArgumentException.class,()->f.bus(property).invokePropertyXml(b,input,correlation));assertEquals(0,calls.get());verifyNoInteractions(f.cases,f.conversations,f.audit);}
    @Test void unsupportedResultRejectedBeforeAudit(){var a=agent(AgentType.PROPERTY,(r,c)->success(AgentType.PROPERTY,Map.of("unknown",1)));assertThrows(IllegalArgumentException.class,()->f.bus(a).invokePropertyXml(request(),input,correlation));verifyNoInteractions(f.audit);}
    @Test void incompleteResultCannotBeEncodedAsSuccess(){var a=agent(AgentType.PROPERTY,(r,c)->AgentResult.needsInput(AgentType.PROPERTY,"synthetic",Map.of(),List.of("location")));assertThrows(IllegalArgumentException.class,()->f.bus(a).invokePropertyXml(request(),input,correlation));verifyNoInteractions(f.audit);}
    @Test void unmappedLegacyFieldRejected(){var unsupported=input.mergeParameters(Map.of("unknown",1));assertThrows(IllegalArgumentException.class,()->PropertyXmlExchange.request(unsupported,correlation));assertEquals(0,calls.get());}
}
