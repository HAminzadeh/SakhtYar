package com.sakhtyar.agents.conversation;

import com.sakhtyar.agents.persistence.*;
import com.sakhtyar.agents.security.AgentDataAdmission;
import com.sakhtyar.casefile.application.CaseAccessService;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AgentConversationAdmissionTest {
    private final AgentConversationRepository conversations=mock(AgentConversationRepository.class);
    private final AgentMessageRepository messages=mock(AgentMessageRepository.class);
    private final AgentRunRepository runs=mock(AgentRunRepository.class);
    private final CaseAccessService cases=mock(CaseAccessService.class);
    private final AgentConversationService service=new AgentConversationService(conversations,messages,runs,new ObjectMapper(),new AgentDataAdmission(cases));
    private final UUID id=UUID.randomUUID(),caseId=UUID.randomUUID();
    @BeforeEach void setup(){SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("owner","",List.of(new SimpleGrantedAuthority("AGENT_USE"))));}
    @AfterEach void clear(){SecurityContextHolder.clearContext();}
    private void existing(String owner,UUID c){when(conversations.findById(id)).thenReturn(Optional.of(new AgentConversationEntity(id,c,owner,Instant.now(),Instant.now())));}
    @Test void crossOwnerReadDenied(){existing("other",caseId);assertThrows(ResponseStatusException.class,()->service.messages(id));verifyNoInteractions(messages);}
    @Test void crossOwnerWriteDenied(){existing("other",caseId);assertThrows(ResponseStatusException.class,()->service.addUserMessage(id,"synthetic"));verifyNoInteractions(messages);}
    @Test void crossCaseReuseDenied(){existing("owner",caseId);assertThrows(ResponseStatusException.class,()->service.ensureConversation(id,UUID.randomUUID()));verify(conversations,never()).save(any());}
    @Test void unknownSuppliedIdNotCreated(){assertThrows(ResponseStatusException.class,()->service.ensureConversation(id,caseId));verify(conversations,never()).save(any());}
    @Test void ownerReadChecksAcl(){existing("owner",caseId);service.messages(id);verify(cases).requireRead(caseId);verify(messages).findAllByConversationIdOrderByCreatedAtAsc(id);}
    @Test void newIdGeneratedServerSide(){assertNotNull(service.ensureConversation(null,caseId));verify(conversations).save(any());verify(cases).requireRead(caseId);}
}
