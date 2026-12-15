package com.sakhtyar.agents.copilot;

import static com.sakhtyar.agents.copilot.CopilotContract.*;
import com.sakhtyar.agents.provider.AiModelRegistry;
import com.sakhtyar.agents.security.AgentDataAdmission;
import com.sakhtyar.agents.toolcalling.CaseToolService;
import com.sakhtyar.audit.application.AuditService;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class Ai10CopilotAdmissionTest {
    private final AgentDataAdmission admission=mock(AgentDataAdmission.class);
    private final CaseToolService tools=mock(CaseToolService.class);
    private final AiModelRegistry models=mock(AiModelRegistry.class);
    private final AuditService audit=mock(AuditService.class);
    private final CopilotService service=new CopilotService(admission,tools,models,audit,true);
    private final UUID caseId=UUID.randomUUID();
    private void auth(String user,String... permissions){SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user,null,Arrays.stream(permissions).map(SimpleGrantedAuthority::new).toList()));when(admission.requireActor()).thenReturn(user);when(admission.requireCase(caseId)).thenReturn(user);}
    private Request general(){return new Request(UUID.randomUUID(),UUID.randomUUID(),Scope.GENERAL,null,Topic.GUIDE,"راهنمای مشارکت در ساخت");}
    @AfterEach void clear(){SecurityContextHolder.clearContext();}
    @Test void guestDenied(){assertThrows(SecurityException.class,()->service.capability(Scope.GENERAL,null));verifyNoInteractions(tools,models,audit);}
    @Test void testerDeniedBeforeAnyService(){auth("tester","AGENT_USE","CASE_READ","ROLE_TESTER");assertThrows(SecurityException.class,()->service.capability(Scope.CASE,caseId));verifyNoInteractions(tools,models,audit);}
    @Test void noAdminEscalation(){auth("reader","AGENT_USE","AI_MANAGE");assertThrows(SecurityException.class,()->service.capability(Scope.ADMIN,null));}
    @Test void propertyPermissionFiltered(){auth("reader","AGENT_USE","CASE_READ");assertFalse(service.capability(Scope.CASE,caseId).topics().contains(Topic.PROPERTY));}
    @Test void featureDisabled(){auth("reader","AGENT_USE");var disabled=new CopilotService(admission,tools,models,audit,false);assertFalse(disabled.capability(Scope.GENERAL,null).enabled());assertThrows(ResponseStatusException.class,()->disabled.create(general()));}
    @Test void persianGuideAndCrossActor(){auth("reader","AGENT_USE");var req=general();var ticket=service.create(req);service.execute(ticket.runId(),req);assertEquals(Status.READY,service.events(ticket.runId(),Scope.GENERAL,null,2).events().getFirst().answer().status());auth("other","AGENT_USE");assertThrows(SecurityException.class,()->service.events(ticket.runId(),Scope.GENERAL,null,0));verifyNoInteractions(tools,models);}
    @Test void caseAclRevoked(){auth("reader","AGENT_USE","CASE_READ");var req=new Request(UUID.randomUUID(),UUID.randomUUID(),Scope.CASE,caseId,Topic.SUMMARY,"خلاصه");var ticket=service.create(req);when(admission.requireCase(caseId)).thenThrow(new ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN));assertThrows(SecurityException.class,()->service.events(ticket.runId(),Scope.CASE,caseId,0));verifyNoInteractions(tools,models);}
    @Test void adminNoNetwork(){auth("admin","ROLE_ADMIN","AGENT_USE","OPERATIONS_READ");when(models.activeProvider()).thenReturn(Optional.empty());var req=new Request(UUID.randomUUID(),UUID.randomUUID(),Scope.ADMIN,null,Topic.HEALTH,"وضعیت");var ticket=service.create(req);service.execute(ticket.runId(),req);assertEquals(4,service.events(ticket.runId(),Scope.ADMIN,null,2).events().getFirst().answer().facts().size());verify(models,never()).status();verifyNoInteractions(tools);}
}
