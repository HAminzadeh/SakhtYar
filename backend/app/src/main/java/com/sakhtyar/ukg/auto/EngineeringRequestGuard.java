package com.sakhtyar.ukg.auto;

import java.util.*;
import java.util.function.Supplier;
import org.slf4j.*;
import org.springframework.context.annotation.Profile;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

@Component
@Profile("(local | development | dev) & !production & !prod & !server & !test")
public final class EngineeringRequestGuard {
    private static final Logger LOG=LoggerFactory.getLogger(EngineeringRequestGuard.class);
    private final EngineeringAccess.Admission admission=new EngineeringAccess.Admission();
    public <T> T run(EngineeringAccess.Capability capability,String scope,String operation,Supplier<T> call){
        var auth=SecurityContextHolder.getContext().getAuthentication();
        boolean authenticated=auth!=null&&auth.isAuthenticated()&&!(auth instanceof AnonymousAuthenticationToken);
        var authorities=new HashSet<String>();
        if(authenticated)auth.getAuthorities().forEach(a->authorities.add(a.getAuthority()));
        // Audit pseudonymous actor and fixed operation only; never supplied identifiers or query payloads.
        String actor=authenticated?DraftGraph.digest("ENGINEERING_AUDIT",auth.getName()):"anonymous";
        String request=UUID.randomUUID().toString();
        String outcome="BLOCKED";
        try{
            if(!EngineeringAccess.permitted(authorities,authenticated,scope,capability))throw new EngineeringReadModel.Fault("ACCESS_DENIED");
            T result=admission.run(call);outcome="ACCEPTED";return result;
        }catch(EngineeringReadModel.Fault e){outcome=e.code;throw e;}
        finally{LOG.info("UKG03_AUTO04 audit operation={} actorHash={} request={} outcome={}",operation,actor,request,outcome);}
    }
}
