package com.sakhtyar.operations;

import com.sakhtyar.audit.application.AuditService;
import com.sakhtyar.intelligence.application.*;
import com.sakhtyar.intelligence.domain.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.core.env.Environment;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class Ai11ControlOverviewTest {
    private final JdbcTemplate jdbc=mock(JdbcTemplate.class);private final AuditService audit=mock(AuditService.class);
    private final IntelligenceComponent component=mock(IntelligenceComponent.class);
    private AiControlOverviewController controller(){when(component.descriptor()).thenReturn(new IntelligenceComponent.ComponentDescriptor("synthetic-read","1","input","input",false));when(component.requiredAuthorities()).thenReturn(Set.of("AGENT_USE"));return new AiControlOverviewController(jdbc,audit,mock(Environment.class),new ComponentRegistry(List.of(component)),new WorkflowDagValidator());}
    private void login(String... codes){SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("synthetic-admin",null,Arrays.stream(codes).map(SimpleGrantedAuthority::new).toList()));}
    @AfterEach void clear(){SecurityContextHolder.clearContext();}
    private WorkflowDefinition workflow(List<String> depends,String version){return new WorkflowDefinition("synthetic-workflow","1",List.of(new WorkflowDefinition.Step("one","synthetic-read",depends,WorkflowDefinition.Condition.ALL_SUCCESS,version)));}
    @Test void nonAdminOverviewDenied(){login("AI_MANAGE");assertThrows(AccessDeniedException.class,()->controller().overview(24,"",""));verifyNoInteractions(jdbc,audit);}
    @Test void exportRequiresAuditRead(){login("ROLE_ADMIN","AI_MANAGE");assertThrows(ResponseStatusException.class,()->controller().export(24,"",""));verifyNoInteractions(jdbc,audit);}
    @Test void invalidWindowDeniedBeforeSql(){login("ROLE_ADMIN","AI_MANAGE");assertThrows(ResponseStatusException.class,()->controller().overview(1000,"",""));verifyNoInteractions(jdbc,audit);}
    @Test void validWorkflowPreviewNeverExecutes() throws Exception{login("ROLE_ADMIN","AI_MANAGE","AGENT_USE");var result=controller().preview(workflow(List.of(),"1")).getBody();assertNotNull(result);assertFalse(result.executionPerformed());assertEquals(1,result.levels().size());verify(component,never()).execute(any());verifyNoInteractions(jdbc,audit);}
    @Test void invalidTopologyRejected(){login("ROLE_ADMIN","AI_MANAGE","AGENT_USE");assertThrows(ResponseStatusException.class,()->controller().preview(workflow(List.of("one"),"1")));verifyNoInteractions(jdbc,audit);}
    @Test void invalidComponentVersionRejected(){login("ROLE_ADMIN","AI_MANAGE","AGENT_USE");assertThrows(ResponseStatusException.class,()->controller().preview(workflow(List.of(),"999")));verifyNoInteractions(jdbc,audit);}
    @Test void workflowRequiresAgentPermission(){login("ROLE_ADMIN","AI_MANAGE");assertThrows(ResponseStatusException.class,()->controller().preview(workflow(List.of(),"1")));verifyNoInteractions(jdbc,audit);}
}
