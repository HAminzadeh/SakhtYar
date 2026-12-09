package com.sakhtyar.agents.security;

import com.sakhtyar.casefile.application.CaseAccessService;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** Server-side admission for REAL agent persistence; never trusts actor fields from requests. */
@Component
public final class AgentDataAdmission {
    private final CaseAccessService cases;
    public AgentDataAdmission(CaseAccessService cases) { this.cases=cases; }
    public String requireActor() {
        var a=SecurityContextHolder.getContext().getAuthentication();
        if(a==null || !a.isAuthenticated() || a instanceof AnonymousAuthenticationToken
                || a.getName()==null || a.getName().isBlank() || a.getAuthorities()==null
                || a.getAuthorities().stream().anyMatch(x->x==null || x.getAuthority()==null || "ROLE_TESTER".equals(x.getAuthority()))
                || a.getAuthorities().stream().noneMatch(x->"AGENT_USE".equals(x.getAuthority()) || "ROLE_ADMIN".equals(x.getAuthority())))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Agent access denied.");
        return a.getName();
    }
    public String requireCase(UUID caseId) {
        String actor=requireActor();
        if(caseId!=null) cases.requireRead(caseId);
        return actor;
    }
    public void requireOwned(String owner,UUID caseId) {
        String actor=requireActor();
        if(owner==null || !owner.equals(actor)) throw notFound();
        if(caseId!=null) cases.requireRead(caseId);
    }
    public static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND,"Agent record not found.");
    }
}
