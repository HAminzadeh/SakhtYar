package com.sakhtyar.agents.provider;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.CancellationException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

/** Request-local guard for the synchronous Gateway. Not a case ACL or session revocation service. */
final class AiExecutionAdmission {
    private final Thread owner=Thread.currentThread();
    private final Authentication authentication;
    private final String name;
    private final Set<String> authorities;

    private AiExecutionAdmission(Authentication authentication, String name, Set<String> authorities) {
        this.authentication = authentication;
        this.name = name;
        this.authorities = authorities;
    }

    static AiExecutionAdmission capture() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken
                || auth.getAuthorities() == null) {
            throw denied();
        }
        String name = auth.getName();
        if (name == null || name.isBlank()) throw denied();
        Set<String> codes = new HashSet<>();
        for (var authority : auth.getAuthorities()) {
            if (authority == null || authority.getAuthority() == null || authority.getAuthority().isBlank()) {
                throw denied();
            }
            codes.add(authority.getAuthority());
        }
        if (codes.contains("ROLE_TESTER")) throw denied();
        if (Thread.currentThread().isInterrupted()) throw new CancellationException("AI_CANCELLED");
        return new AiExecutionAdmission(auth, name, Set.copyOf(codes));
    }

    void requireModelUse() {
        requireUnchanged();
        if(!authorities.contains("AGENT_USE")&&!authorities.contains("ROLE_ADMIN"))throw denied();
    }

    void requireUnchanged() {
        if(Thread.currentThread()!=owner)throw denied();
        AiExecutionAdmission current = capture();
        if (current.authentication != authentication || !name.equals(current.name)
                || !authorities.equals(current.authorities)) {
            throw new SecurityException("AI_EXECUTION_CONTEXT_CHANGED");
        }
    }

    private static SecurityException denied() {
        return new SecurityException("AI_REAL_ADMISSION_DENIED");
    }
}
