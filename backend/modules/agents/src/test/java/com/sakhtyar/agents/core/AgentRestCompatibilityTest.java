package com.sakhtyar.agents.core;

import com.sakhtyar.agents.api.AgentDtos.AgentChatRequest;
import com.sakhtyar.agents.orchestrator.AgentWorkflowResult;
import com.sakhtyar.agentcontracts.ContractXmlCodec;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
import org.springframework.security.core.context.SecurityContextHolder;
import tools.jackson.databind.ObjectMapper;
import static com.sakhtyar.agents.core.AgentBoundaryFixture.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AgentRestCompatibilityTest {
    private final AgentBoundaryFixture f=new AgentBoundaryFixture();
    private final ObjectMapper json=new ObjectMapper();
    @BeforeEach void setup(){auth("synthetic-actor","AGENT_USE");}
    @AfterEach void clear(){SecurityContextHolder.clearContext();}
    @Test void legacyChatJsonHasNoMandatoryXmlField() throws Exception {
        var node=json.readTree(json.writeValueAsString(new AgentChatRequest(f.conversationId,f.caseId,"متن مصنوعی",Map.of("landAreaM2",new BigDecimal("500.125")))));
        assertEquals(4,node.size());assertEquals(f.conversationId.toString(),node.get("conversationId").asText());assertEquals(f.caseId.toString(),node.get("caseId").asText());assertEquals("متن مصنوعی",node.get("message").asText());assertEquals(0,new BigDecimal("500.125").compareTo(node.get("parameters").get("landAreaM2").decimalValue()));assertFalse(node.has("xml"));
    }
    @Test void workflowJsonPreservesStatusNumbersAndMissingFields() throws Exception {
        var result=new AgentResult(AgentType.PROPERTY,AgentStatus.PARTIAL,"متن مصنوعی",Map.of("landAreaM2",new BigDecimal("500.125")),List.of("synthetic-warning"),List.of("location"),0.5,Instant.parse("2026-01-01T00:00:00Z"));
        var workflow=new AgentWorkflowResult("1.0",f.request.requestId(),f.conversationId,f.caseId,AgentIntent.PROPERTY_ANALYSIS,AgentWorkflowType.PROPERTY_ANALYSIS,AgentStatus.PARTIAL,"متن مصنوعی",Map.of("landAreaM2",new BigDecimal("500.125")),List.of(),Map.of("PROPERTY",result),List.of("location"));
        var node=json.readTree(json.writeValueAsString(workflow));assertEquals("1.0",node.get("schemaVersion").asText());assertEquals("PROPERTY_ANALYSIS",node.get("workflow").asText());assertEquals("PARTIAL",node.get("status").asText());assertEquals("location",node.get("missingFields").get(0).asText());
        var p=node.get("results").get("PROPERTY");assertEquals("synthetic-warning",p.get("warnings").get(0).asText());assertEquals(0,new BigDecimal("500.125").compareTo(p.get("data").get("landAreaM2").decimalValue()));assertFalse(node.has("xml"));
    }
    @Test void propertyOptInXmlAndLegacyReturnIdenticalSyntheticFacts(){
        var calls=new AtomicInteger();var request=new AgentRequest(f.request.requestId(),f.conversationId,f.caseId,"",Map.of("landAreaM2",new BigDecimal("500.125"),"existingFloors",2));
        var p=agent(AgentType.PROPERTY,(r,c)->{calls.incrementAndGet();return success(AgentType.PROPERTY,r.parameters());});var bus=f.bus(p);var legacy=bus.invoke(AgentType.PROPERTY,request);UUID cor=UUID.randomUUID();var exchange=bus.invokePropertyXml(PropertyXmlExchange.request(request,cor),request,cor);
        assertEquals(legacy.data(),exchange.legacy().data());assertEquals(legacy.status(),exchange.legacy().status());assertEquals(2,calls.get());var decoded=ContractXmlCodec.decode(exchange.xml(),AgentXmlDescriptors.require(AgentType.PROPERTY).output());assertEquals("500.125",decoded.root().child("payload").child("landAreaM2").text());
    }
    @Test void unsupportedXmlVersionNeverFallsBackToLegacy(){
        var calls=new AtomicInteger();var request=new AgentRequest(f.request.requestId(),f.conversationId,f.caseId,"",Map.of("landAreaM2",new BigDecimal("500.125")));UUID cor=UUID.randomUUID();var p=agent(AgentType.PROPERTY,(r,c)->{calls.incrementAndGet();return success(AgentType.PROPERTY,r.parameters());});
        byte[] wrong=new String(PropertyXmlExchange.request(request,cor),StandardCharsets.UTF_8).replace("version=\"1.0\"","version=\"9.0\"").getBytes(StandardCharsets.UTF_8);
        assertThrows(IllegalArgumentException.class,()->f.bus(p).invokePropertyXml(wrong,request,cor));assertEquals(0,calls.get());verifyNoInteractions(f.cases,f.conversations,f.audit);
    }
    @Test void existingDescriptorTypeAndVersionPreserved(){var metadata=AgentXmlDescriptors.metadata(AgentXmlDescriptors.require(AgentType.PROPERTY).input(),"AgentRequest");assertEquals("AgentRequest",metadata.get("type"));assertEquals("1.0",metadata.get("schemaVersion"));assertEquals(Boolean.FALSE,metadata.get("xmlActive"));}
}
