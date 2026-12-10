package com.sakhtyar.agents.api;

import com.sakhtyar.agentcontracts.ContractSchemas;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;

class ContractInspectorTest {
    private final ContractInspectorController inspector=new ContractInspectorController();
    private void auth(String... roles){SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("synthetic","",Arrays.stream(roles).map(SimpleGrantedAuthority::new).toList()));}
    @AfterEach void clear(){SecurityContextHolder.clearContext();}
    @Test void adminListsOnlyReviewedSchemaMetadata(){auth("ROLE_ADMIN","AI_MANAGE");var rows=inspector.schemas();assertEquals(40,rows.size());assertEquals(40,new HashSet<>(rows).size());assertTrue(rows.stream().allMatch(r->r.version().equals("1.0")));assertTrue(rows.stream().anyMatch(r->r.root().equals("PropertyRequest")));}
    @Test void fixedSyntheticSelfCheckIsLocalAndReadOnly(){auth("ROLE_ADMIN","AI_MANAGE");assertEquals("VALID_SYNTHETIC_FIXTURE",inspector.selfCheck().code());assertEquals(0,ContractInspectorController.class.getDeclaredConstructors()[0].getParameterCount());}
    @Test void absentAndAnonymousAuthenticationDenied(){assertThrows(ResponseStatusException.class,inspector::schemas);SecurityContextHolder.getContext().setAuthentication(new AnonymousAuthenticationToken("synthetic","anonymous",List.of(new SimpleGrantedAuthority("ROLE_ADMIN"),new SimpleGrantedAuthority("AI_MANAGE"))));assertThrows(ResponseStatusException.class,inspector::selfCheck);}
    @Test void bothManagementAndAdminAuthorityRequired(){auth("AI_MANAGE");assertThrows(ResponseStatusException.class,inspector::schemas);auth("ROLE_ADMIN");assertThrows(ResponseStatusException.class,inspector::selfCheck);}
    @Test void testerDeniedEvenWithAllAdminRoles(){auth("ROLE_TESTER","ROLE_ADMIN","AI_MANAGE");assertThrows(ResponseStatusException.class,inspector::schemas);assertThrows(ResponseStatusException.class,inspector::selfCheck);}
    @Test void malformedFixtureReturnsOnlyFixedError(){var ex=assertThrows(ResponseStatusException.class,()->ContractInspectorController.validateFixture("<!DOCTYPE x><SYNTHETIC_SECRET/>".getBytes(StandardCharsets.UTF_8)));assertEquals("CONTRACT_INSPECTOR_CHECK_FAILED",ex.getReason());assertFalse(ex.toString().contains("SYNTHETIC_SECRET"));}
    @Test void oversizeFixtureRejected(){var ex=assertThrows(ResponseStatusException.class,()->ContractInspectorController.validateFixture(new byte[ContractSchemas.MAX_BYTES+1]));assertEquals("CONTRACT_INSPECTOR_CHECK_FAILED",ex.getReason());}
}
