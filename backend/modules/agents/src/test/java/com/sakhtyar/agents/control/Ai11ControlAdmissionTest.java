package com.sakhtyar.agents.control;

import java.math.BigDecimal;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;

class Ai11ControlAdmissionTest {
    private void login(String... codes){SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("synthetic-admin",null,Arrays.stream(codes).map(SimpleGrantedAuthority::new).toList()));}
    @AfterEach void clear(){SecurityContextHolder.clearContext();}
    @Test void missingAuthenticationDenied(){assertThrows(AccessDeniedException.class,ControlPlaneAdmission::capture);}
    @Test void testerDenied(){login("ROLE_ADMIN","AI_MANAGE","ROLE_TESTER");assertThrows(AccessDeniedException.class,ControlPlaneAdmission::capture);}
    @Test void managerWithoutAdminDenied(){login("AI_MANAGE");assertThrows(AccessDeniedException.class,ControlPlaneAdmission::capture);}
    @Test void adminWithGranularPermission(){login("ROLE_ADMIN","AI_MANAGE");var a=ControlPlaneAdmission.capture();assertFalse(a.has("AUDIT_READ"));a.recheck();}
    @Test void changedAuthenticationDenied(){login("ROLE_ADMIN","AI_MANAGE");var a=ControlPlaneAdmission.capture();login("ROLE_ADMIN","AI_MANAGE","AUDIT_READ");assertThrows(AccessDeniedException.class,a::recheck);}
    @Test void validLocalCatalogue(){AdminCatalogueRules.provider("local","Local","OLLAMA","http://127.0.0.1:11434",true,"LOCAL",10,90);}
    @Test void credentialUrlAndEnabledCloudRejected(){assertThrows(ResponseStatusException.class,()->AdminCatalogueRules.provider("bad","Bad","OLLAMA","https://name:secret@example.com",false,"CLOUD",10,90));assertThrows(ResponseStatusException.class,()->AdminCatalogueRules.provider("bad","Bad","CLOUD","https://example.com",true,"CLOUD",10,90));}
    @Test void unsafeModelNumbersRejected(){assertThrows(ResponseStatusException.class,()->AdminCatalogueRules.model(UUID.randomUUID(),"m","M","m",10,10,null,null,null));assertThrows(ResponseStatusException.class,()->AdminCatalogueRules.model(UUID.randomUUID(),"m","M","m",100,20,null,new BigDecimal("1e2147483647"),null));}
}
