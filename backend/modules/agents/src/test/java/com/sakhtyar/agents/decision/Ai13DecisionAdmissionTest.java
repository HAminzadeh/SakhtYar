package com.sakhtyar.agents.decision;

import static com.sakhtyar.agents.decision.DecisionContract.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.sakhtyar.agents.security.AgentDataAdmission;
import com.sakhtyar.analysis.feasibility.application.FeasibilityService;
import com.sakhtyar.finance.api.FinanceDtos.FinancialAnalysisResponse;
import com.sakhtyar.finance.application.FinancialAnalysisService;
import com.sakhtyar.regulation.application.RegulationEvidenceService;
import com.sakhtyar.regulation.application.RegulationService;
import java.math.BigDecimal;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;

class Ai13DecisionAdmissionTest {
    private final AgentDataAdmission admission=mock(AgentDataAdmission.class);
    private final FinancialAnalysisService finance=mock(FinancialAnalysisService.class);
    private final FeasibilityService feasibility=mock(FeasibilityService.class);
    private final RegulationService regulations=mock(RegulationService.class);
    private final RegulationEvidenceService evidence=mock(RegulationEvidenceService.class);
    private final UUID caseId=UUID.randomUUID(),id=new UUID(0,1),id2=new UUID(0,2);
    private DecisionService service(boolean enabled){return new DecisionService(admission,finance,feasibility,regulations,evidence,enabled);}
    private void auth(String... permissions){SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("reader",null,Arrays.stream(permissions).map(SimpleGrantedAuthority::new).toList()));when(admission.requireCase(caseId)).thenReturn("reader");}
    private DecisionRequest request(){return new DecisionRequest(VERSION,List.of(id,id2),"IRR",new BigDecimal("10000"),List.of(new Criterion(Metric.COST,new BigDecimal("100"))));}
    private void evidence(){when(evidence.municipalityInputs(caseId)).thenReturn(Map.of("source","APPROVED_PUBLISHED_KNOWLEDGE","reviewRequired",true,"verifiedUrbanRuleIds",List.of(),"conflictingFields",List.of()));}
    @AfterEach void clear(){SecurityContextHolder.clearContext();Thread.interrupted();}
    @Test void noAuthentication(){when(admission.requireCase(caseId)).thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN));assertThrows(ResponseStatusException.class,()->service(true).compare(caseId,request()));verifyNoInteractions(finance,feasibility,regulations,evidence);}
    @Test void testerDenied(){auth("AGENT_USE","CASE_READ","ROLE_TESTER");assertThrows(ResponseStatusException.class,()->service(true).compare(caseId,request()));verifyNoInteractions(finance,feasibility,regulations,evidence);}
    @Test void caseReadAuthorityRequired(){auth("AGENT_USE");assertThrows(ResponseStatusException.class,()->service(true).compare(caseId,request()));verifyNoInteractions(finance,feasibility,regulations,evidence);}
    @Test void featureDisabled(){auth("AGENT_USE","CASE_READ");assertFalse(service(false).capability(caseId).enabled());assertEquals(503,assertThrows(ResponseStatusException.class,()->service(false).compare(caseId,request())).getStatusCode().value());verifyNoInteractions(finance,feasibility,regulations,evidence);}
    @Test void foreignSourceDeniedBeforeFeasibility(){auth("AGENT_USE","CASE_READ");evidence();var foreign=mock(FinancialAnalysisResponse.class);when(foreign.id()).thenReturn(id);when(foreign.caseId()).thenReturn(UUID.randomUUID());when(finance.get(id)).thenReturn(foreign);assertEquals(404,assertThrows(ResponseStatusException.class,()->service(true).compare(caseId,request())).getStatusCode().value());verifyNoInteractions(feasibility,regulations);}
    @Test void actorChangesDuringRead(){auth("AGENT_USE","CASE_READ");evidence();when(finance.get(id)).thenAnswer(x->{auth("AGENT_USE","CASE_READ");return null;});assertEquals(404,assertThrows(ResponseStatusException.class,()->service(true).compare(caseId,request())).getStatusCode().value());verifyNoInteractions(feasibility,regulations);}
    @Test void revokedCase(){auth("AGENT_USE","CASE_READ");when(admission.requireCase(caseId)).thenReturn("reader").thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND));assertThrows(ResponseStatusException.class,()->service(true).compare(caseId,request()));verifyNoInteractions(finance,feasibility,regulations,evidence);}
    @Test void interruptedBeforeRead(){auth("AGENT_USE","CASE_READ");Thread.currentThread().interrupt();assertThrows(java.util.concurrent.CancellationException.class,()->service(true).compare(caseId,request()));verifyNoInteractions(finance,feasibility,regulations,evidence);}
    @Test void noLegalCertificationOrWriteCapability(){auth("AGENT_USE","CASE_READ");var c=service(true).capability(caseId);assertFalse(c.legalCoverageCertified());assertFalse(c.modelInvoked());assertFalse(c.writeEnabled());verifyNoInteractions(finance,feasibility,regulations,evidence);}
}
