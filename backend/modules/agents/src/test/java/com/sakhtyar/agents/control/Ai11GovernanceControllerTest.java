package com.sakhtyar.agents.control;

import com.sakhtyar.agents.provider.AiPromptRegistryService;
import com.sakhtyar.agents.provider.Phase06FakeAiModelProvider;
import com.sakhtyar.agents.core.AgentRegistry;
import com.sakhtyar.audit.application.AuditService;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static com.sakhtyar.agents.control.RouteChangeRules.*;

class Ai11GovernanceControllerTest {
    private final JdbcTemplate jdbc=mock(JdbcTemplate.class);
    private final AuditService audit=mock(AuditService.class);
    private final AiPromptRegistryService prompts=mock(AiPromptRegistryService.class);
    private final PromptGovernanceController controller=new PromptGovernanceController(jdbc,prompts,audit);
    private final UUID promptId=UUID.randomUUID(),versionId=UUID.randomUUID();private final String hash="1".repeat(64);
    @BeforeEach void login(){SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("synthetic-admin",null,List.of(new SimpleGrantedAuthority("ROLE_ADMIN"),new SimpleGrantedAuthority("AI_MANAGE"))));}
    @AfterEach void clear(){SecurityContextHolder.clearContext();}
    private Map<String,Object> candidate(){return Map.of("id",versionId,"content_sha256",hash,"version_no",2,"lifecycle_status","DRAFT","review_revision",1L);}
    private void stubPrompt(){when(jdbc.queryForList("select id from ai_prompt where id=? for update",promptId)).thenReturn(List.of(Map.of("id",promptId)));when(jdbc.queryForList("select id,version_no,content_sha256,lifecycle_status,review_revision from ai_prompt_version where prompt_id=? and lifecycle_status='PRODUCTION'",promptId)).thenReturn(List.of());for(String suffix:List.of(""," for update"))when(jdbc.queryForList("select id,version_no,content_sha256,lifecycle_status,review_revision from ai_prompt_version where id=? and prompt_id=?"+suffix,versionId,promptId)).thenReturn(List.of(candidate()));}
    @Test void unreviewedRouteCannotWrite(){var s=new RouteGovernanceService(jdbc,audit,mock(AgentRegistry.class));assertThrows(ResponseStatusException.class,()->s.apply(new RouteGovernanceService.Change(null,null,null,false,null)));verifyNoInteractions(jdbc,audit);}
    @Test void unauthorizedPromptCannotRead(){SecurityContextHolder.clearContext();assertThrows(AccessDeniedException.class,()->controller.preview(promptId,versionId,"STAGE"));verifyNoInteractions(jdbc,prompts,audit);}
    @Test void stageBindsHashAndAudits(){stubPrompt();var preview=controller.preview(promptId,versionId,"STAGE").getBody();assertNotNull(preview);controller.stage(promptId,versionId,new PromptGovernanceController.Approval(hash,null,true,preview.receipt()));verify(prompts).stage(promptId,versionId);verify(audit).record(eq("AI_PROMPT"),eq(versionId),eq("PROMPT_STAGE"),argThat(m->m.keySet().equals(Set.of("source","version","status"))));}
    @Test void changedPromptHashCannotStage(){stubPrompt();var p=controller.preview(promptId,versionId,"STAGE").getBody();assertThrows(ResponseStatusException.class,()->controller.stage(promptId,versionId,new PromptGovernanceController.Approval("2".repeat(64),null,true,p.receipt())));verifyNoInteractions(prompts,audit);}
    @Test void activeVersionChangeCannotStage(){stubPrompt();var p=controller.preview(promptId,versionId,"STAGE").getBody();UUID active=UUID.randomUUID();when(jdbc.queryForList("select id,version_no,content_sha256,lifecycle_status,review_revision from ai_prompt_version where prompt_id=? and lifecycle_status='PRODUCTION'",promptId)).thenReturn(List.of(Map.of("id",active,"version_no",1,"content_sha256","3".repeat(64),"lifecycle_status","PRODUCTION","review_revision",1L)));assertThrows(ResponseStatusException.class,()->controller.stage(promptId,versionId,new PromptGovernanceController.Approval(hash,null,true,p.receipt())));verifyNoInteractions(prompts,audit);}
    @Test void consumedReceiptCannotReplayEvenIfMockStateUnchanged(){stubPrompt();var p=controller.preview(promptId,versionId,"STAGE").getBody();var a=new PromptGovernanceController.Approval(hash,null,true,p.receipt());controller.stage(promptId,versionId,a);assertThrows(ResponseStatusException.class,()->controller.stage(promptId,versionId,a));verify(prompts,times(1)).stage(promptId,versionId);}
    @Test void auditFailureConsumesReceiptWithoutRetry(){stubPrompt();var p=controller.preview(promptId,versionId,"STAGE").getBody();var a=new PromptGovernanceController.Approval(hash,null,true,p.receipt());doThrow(new IllegalStateException("synthetic audit unavailable")).when(audit).record(eq("AI_PROMPT"),eq(versionId),eq("PROMPT_STAGE"),anyMap());assertThrows(IllegalStateException.class,()->controller.stage(promptId,versionId,a));assertThrows(ResponseStatusException.class,()->controller.stage(promptId,versionId,a));verify(prompts,times(1)).stage(promptId,versionId);}
    @Test void fixtureRunsOnlySyntheticContract(){var p=new PlaygroundSafetyController(false);var out=p.fixture(new PlaygroundSafetyController.FixtureRequest(Phase06FakeAiModelProvider.Failure.NONE)).getBody();assertEquals("STRUCTURE_VALIDATED",out.get("status"));assertEquals(0,out.get("externalEffects"));assertEquals(false,out.get("qualityGate"));}
    @Test void fixtureInvalidSchemaRejected(){var p=new PlaygroundSafetyController(false);assertEquals("FIXTURE_SCHEMA_REJECTED",p.fixture(new PlaygroundSafetyController.FixtureRequest(Phase06FakeAiModelProvider.Failure.INVALID_SCHEMA)).getBody().get("status"));}
    @Test void fixtureTimeoutDoesNotClaimSuccess(){var p=new PlaygroundSafetyController(false);var out=p.fixture(new PlaygroundSafetyController.FixtureRequest(Phase06FakeAiModelProvider.Failure.TIMEOUT)).getBody();assertEquals("FIXTURE_EXECUTION_REJECTED",out.get("status"));assertEquals(2,out.get("attempts"));}
}
