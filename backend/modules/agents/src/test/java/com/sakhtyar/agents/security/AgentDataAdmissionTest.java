package com.sakhtyar.agents.security;

import com.sakhtyar.casefile.application.CaseAccessService;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AgentDataAdmissionTest {
    private final CaseAccessService cases=mock(CaseAccessService.class);
    private final AgentDataAdmission admission=new AgentDataAdmission(cases);
    private final UUID id=UUID.randomUUID();
    private void auth(String name,String... roles){SecurityContextHolder.getContext().setAuthentication(
        new UsernamePasswordAuthenticationToken(name,"",java.util.Arrays.stream(roles).map(SimpleGrantedAuthority::new).toList()));}
    @AfterEach void clear(){SecurityContextHolder.clearContext();}
    @Test void anonymousDenied(){assertThrows(ResponseStatusException.class,admission::requireActor);verifyNoInteractions(cases);}
    @Test void testerEvenAdminDenied(){auth("a","ROLE_ADMIN","ROLE_TESTER");assertThrows(ResponseStatusException.class,()->admission.requireCase(id));verifyNoInteractions(cases);}
    @Test void unrelatedAuthorityDenied(){auth("a","CASE_READ");assertThrows(ResponseStatusException.class,admission::requireActor);}
    @Test void nonOwnerDeniedBeforeCaseLookup(){auth("a","AGENT_USE");assertThrows(ResponseStatusException.class,()->admission.requireOwned("b",id));verifyNoInteractions(cases);}
    @Test void ownerRequiresCaseAcl(){auth("a","AGENT_USE");admission.requireOwned("a",id);verify(cases).requireRead(id);}
    @Test void noCaseStillRequiresOwner(){auth("a","AGENT_USE");admission.requireOwned("a",null);assertThrows(ResponseStatusException.class,()->admission.requireOwned("b",null));verifyNoInteractions(cases);}
    @Test void revokedCaseRejected(){auth("a","AGENT_USE");doThrow(AgentDataAdmission.notFound()).when(cases).requireRead(id);assertThrows(ResponseStatusException.class,()->admission.requireOwned("a",id));}
}
