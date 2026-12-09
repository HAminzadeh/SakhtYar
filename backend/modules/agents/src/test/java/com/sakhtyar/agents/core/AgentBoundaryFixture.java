package com.sakhtyar.agents.core;

import com.sakhtyar.agents.conversation.AgentConversationService;
import com.sakhtyar.agents.security.AgentDataAdmission;
import com.sakhtyar.audit.application.AuditService;
import com.sakhtyar.casefile.application.CaseAccessService;
import java.time.Instant;
import java.util.*;
import java.util.function.BiFunction;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import static org.mockito.Mockito.mock;

final class AgentBoundaryFixture {
    final CaseAccessService cases=mock(CaseAccessService.class);
    final AgentConversationService conversations=mock(AgentConversationService.class);
    final AuditService audit=mock(AuditService.class);
    final UUID caseId=UUID.randomUUID(), conversationId=UUID.randomUUID();
    final AgentRequest request=new AgentRequest(UUID.randomUUID(),conversationId,caseId,"synthetic",Map.of());
    AgentBus bus(SakhtyarAgent... agents){return new AgentBus(new AgentRegistry(List.of(agents)),audit,new AgentDataAdmission(cases),conversations);}
    static void auth(String actor,String... roles){
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(actor,"synthetic",Arrays.stream(roles).map(SimpleGrantedAuthority::new).toList()));
    }
    static SakhtyarAgent agent(AgentType type,BiFunction<AgentRequest,AgentExecutionContext,AgentResult> function){
        return new SakhtyarAgent(){public AgentType type(){return type;}public AgentResult execute(AgentRequest r,AgentExecutionContext c){return function.apply(r,c);}};
    }
    static AgentResult success(AgentType t,Map<String,Object> data){return new AgentResult(t,AgentStatus.SUCCESS,"synthetic",data,List.of(),List.of(),1,Instant.now());}
}
