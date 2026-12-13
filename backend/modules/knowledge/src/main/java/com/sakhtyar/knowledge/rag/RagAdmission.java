package com.sakhtyar.knowledge.rag;

import java.util.HashSet;
import java.util.Set;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

/** No public/case/TEST access until a trusted publication ACL is available. */
final class RagAdmission {
    private final Authentication authentication;
    private final String name;
    private final Set<String> authorities;
    private final Thread owner=Thread.currentThread();
    private RagAdmission(Authentication authentication,String name,Set<String> authorities) {
        this.authentication=authentication; this.name=name; this.authorities=authorities;
    }
    static RagAdmission capture() {
        Authentication auth=SecurityContextHolder.getContext().getAuthentication();
        if(auth==null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken
                || auth.getName()==null || auth.getName().isBlank() || auth.getAuthorities()==null) throw denied();
        Set<String> codes=new HashSet<>();
        for(var a:auth.getAuthorities()) {
            if(a==null || a.getAuthority()==null || a.getAuthority().isBlank()) throw denied();
            codes.add(a.getAuthority());
        }
        if(codes.contains("ROLE_TESTER") || !codes.contains("ROLE_ADMIN") || !codes.contains("USER_MANAGE")) throw denied();
        return new RagAdmission(auth,auth.getName(),Set.copyOf(codes));
    }
    void recheck() {
        if(Thread.currentThread()!=owner) throw denied();
        RagAdmission current=capture();
        if(authentication!=current.authentication || !name.equals(current.name) || !authorities.equals(current.authorities)) throw denied();
    }
    private static AccessDeniedException denied(){return new AccessDeniedException("RAG_ADMIN_ACCESS_DENIED");}
}
