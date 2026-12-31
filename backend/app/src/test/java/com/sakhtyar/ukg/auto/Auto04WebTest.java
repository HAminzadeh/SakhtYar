package com.sakhtyar.ukg.auto;

import org.junit.jupiter.api.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.junit.jupiter.api.Assertions.*;

class Auto04WebTest {
    private static final String BASE="/api/v1/admin/operations/engineering";
    AutoSyncLifecycle lifecycle;
    EngineeringReadModel model;
    EngineeringAgentTools tools;
    MockMvc mvc;
    @BeforeEach void setup(){
        model=Auto04Fixture.model();lifecycle=mock(AutoSyncLifecycle.class);when(lifecycle.readModel()).thenReturn(model);
        var guard=new EngineeringRequestGuard();tools=new EngineeringAgentTools(lifecycle,guard);
        mvc=MockMvcBuilders.standaloneSetup(new EngineeringController(lifecycle,guard,tools)).build();
    }
    @AfterEach void clear(){SecurityContextHolder.clearContext();}
    void principal(String... roles){
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("fixture-user","",AuthorityUtils.createAuthorityList(roles)));
    }
    String snapshot(){return model.state().current().snapshot();}
    @Test void apiContract()throws Exception{
        principal("OPERATIONS_READ");
        mvc.perform(get(BASE+"/facts").param("snapshot",snapshot()).param("size","1"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(1)).andExpect(jsonPath("$.incomplete").value(true));
        mvc.perform(get(BASE+"/facts").param("snapshot",snapshot()).param("hash","MATCH (n)"))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_ID"));
        mvc.perform(get(BASE+"/evidence").param("snapshot",DraftGraph.digest("other-scope")).param("id",Auto04Fixture.A)).andExpect(status().isNotFound());
    }
    @Test void retryAndDenied()throws Exception{
        principal("OPERATIONS_READ");mvc.perform(post(BASE+"/retry")).andExpect(status().isForbidden());verify(lifecycle,never()).retry();
        principal("AGENT_USE");mvc.perform(get(BASE+"/snapshots")).andExpect(status().isForbidden());
        principal("OPERATIONS_READ","USER_MANAGE");when(lifecycle.retry()).thenReturn(true,false);
        mvc.perform(post(BASE+"/retry")).andExpect(status().isAccepted()).andExpect(jsonPath("$.publicationAllowed").value(false));
        mvc.perform(post(BASE+"/retry")).andExpect(status().isConflict());
    }
    @Test void agentContract(){
        principal("OPERATIONS_READ","AGENT_USE");
        var c=tools.execute(new EngineeringAgentTools.Input("local",snapshot(),Auto04Fixture.A,2,10));
        assertEquals("ENGINEERING_DRAFT",c.knowledgeClass());assertFalse(c.publicationAllowed());assertFalse(c.mutationAllowed());
        assertFalse(c.impact().paths().isEmpty());assertNotNull(c.impact().paths().getFirst().node().evidence());
        assertThrows(EngineeringReadModel.Fault.class,()->tools.execute(new EngineeringAgentTools.Input("other",snapshot(),Auto04Fixture.A,2,10)));
    }
}
