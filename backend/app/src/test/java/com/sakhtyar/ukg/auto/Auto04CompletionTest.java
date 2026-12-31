package com.sakhtyar.ukg.auto;

import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class Auto04CompletionTest {
    @Test void signedLocalApproval()throws Exception{Auto04ApprovalFixture.verify();}
    @Test void localContextNeverEnablesGlobalPublication(){
        var lifecycle=mock(AutoSyncLifecycle.class);
        var model=Auto04Fixture.model();
        when(lifecycle.readModel()).thenReturn(model);
        when(lifecycle.approved(any(EngineeringReadModel.Version.class))).thenReturn(true);
        var tools=new EngineeringAgentTools(lifecycle,new EngineeringRequestGuard());
        var input=new EngineeringAgentTools.Input("local",model.state().current().snapshot(),Auto04Fixture.A,1,10);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
            "fixture","",AuthorityUtils.createAuthorityList("OPERATIONS_READ","AGENT_USE")));
        try{
            var approved=tools.execute(input);
            assertEquals("ENGINEERING_APPROVED_LOCAL",approved.knowledgeClass());
            assertTrue(approved.localPublicationAllowed());
            assertFalse(approved.publicationAllowed());
            assertFalse(approved.mutationAllowed());
            model.invalidate();
            var stale=tools.execute(input);
            assertEquals("ENGINEERING_DRAFT",stale.knowledgeClass());
            assertFalse(stale.localPublicationAllowed());
        }finally{SecurityContextHolder.clearContext();}
    }
}
