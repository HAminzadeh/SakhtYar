package com.sakhtyar.agents.control;

import java.util.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

/** Defense in depth: no caller-supplied actor or permission set. */
public record ControlPlaneAdmission(Authentication authentication,String actor,Set<String> authorities) {
    public static ControlPlaneAdmission capture(){
        var a=SecurityContextHolder.getContext().getAuthentication();
        if(a==null||a.getAuthorities()==null)throw denied();
        Set<String> codes=new HashSet<>();
        for(var g:a.getAuthorities()){if(g==null||g.getAuthority()==null)throw denied();codes.add(g.getAuthority());}
        if(!RouteChangeRules.permitted(a.isAuthenticated(),a instanceof AnonymousAuthenticationToken,a.getName(),codes))throw denied();
        return new ControlPlaneAdmission(a,a.getName(),Set.copyOf(codes));
    }
    public void recheck(){var current=capture();if(current.authentication()!=authentication||!actor.equals(current.actor())||!authorities.equals(current.authorities()))throw denied();}
    public String receiptSubject(){StringBuilder s=new StringBuilder();s.append(actor.length()).append(':').append(actor);for(String code:new TreeSet<>(authorities))s.append(code.length()).append(':').append(code);return s.toString();}
    public boolean has(String... permissions){return authorities.containsAll(List.of(permissions));}
    private static AccessDeniedException denied(){return new AccessDeniedException("AI_CONTROL_ACCESS_DENIED");}
}
