package com.sakhtyar.agents.memory;

import com.sakhtyar.agents.security.AgentDataAdmission;
import com.sakhtyar.casefile.application.CaseAccessService;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class Ai07ConversationMemoryServiceTest {
    private static final Instant NOW=Instant.parse("2026-01-01T00:00:00Z");
    private final UUID id=UUID.randomUUID(), caseId=UUID.randomUUID();
    private final CaseAccessService cases=mock(CaseAccessService.class);
    private final FakeStore store=new FakeStore();
    private final AgentDataAdmission admission=new AgentDataAdmission(cases);
    private final Clock clock=Clock.fixed(NOW,ZoneOffset.UTC);
    private final ConversationMemoryService service=new ConversationMemoryService(store,admission,true,clock);
    private MemoryScope key;
    private void actor(String name,String role) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(name,"",List.of(new SimpleGrantedAuthority("AGENT_USE"),new SimpleGrantedAuthority(role))));
    }
    @BeforeEach void setup(){actor("owner","ROLE_USER");key=new MemoryScope("owner",caseId,id);store.policies.put(id,new MemoryStore.Policy(key,0,null,null));}
    @AfterEach void clear(){SecurityContextHolder.clearContext();}
    private void status(HttpStatus code,Runnable action){assertEquals(code,assertThrows(ResponseStatusException.class,action::run).getStatusCode());}
    @Test void defaultNoConsent(){assertFalse(service.status(id,caseId).optedIn());status(HttpStatus.CONFLICT,()->service.context(id,caseId,4096));assertEquals(0,store.reads);}
    @Test void anonymousDenied(){SecurityContextHolder.clearContext();status(HttpStatus.FORBIDDEN,()->service.status(id,caseId));assertEquals(0,store.lookups);}
    @Test void testerDenied(){actor("owner","ROLE_TESTER");status(HttpStatus.FORBIDDEN,()->service.status(id,caseId));assertEquals(0,store.lookups);}
    @Test void crossOwnerDenied(){actor("other","ROLE_USER");status(HttpStatus.NOT_FOUND,()->service.status(id,caseId));assertEquals(0,store.reads);}
    @Test void crossCaseDenied(){status(HttpStatus.NOT_FOUND,()->service.status(id,UUID.randomUUID()));assertEquals(0,store.reads);}
    @Test void wrongConversationDenied(){status(HttpStatus.NOT_FOUND,()->service.status(UUID.randomUUID(),caseId));}
    @Test void revokedCaseDenied(){doThrow(new ResponseStatusException(HttpStatus.NOT_FOUND)).when(cases).requireRead(caseId);status(HttpStatus.NOT_FOUND,()->service.status(id,caseId));}
    @Test void featureDisabled(){var off=new ConversationMemoryService(store,admission,false,clock);status(HttpStatus.SERVICE_UNAVAILABLE,()->off.status(id,caseId));assertEquals(0,store.lookups);}
    @Test void explicitConsentAndIdempotentSameRevision(){var s=service.optIn(id,caseId,0,7);assertTrue(s.optedIn());assertEquals(1,s.revision());assertEquals(NOW,s.enabledSince());assertEquals(1,service.optIn(id,caseId,1,7).revision());assertEquals(1,store.writes);}
    @Test void staleRevisionRejected(){service.optIn(id,caseId,0,7);status(HttpStatus.CONFLICT,()->service.optOut(id,caseId,0));assertEquals(1,store.writes);}
    @Test void invalidRetentionRejected(){status(HttpStatus.BAD_REQUEST,()->service.optIn(id,caseId,0,31));assertEquals(0,store.writes);}
    @Test void optOutDisablesReadAndKeepsSource(){service.optIn(id,caseId,0,7);store.rows(key).add(new MemoryWindow.Entry(UUID.randomUUID(),"USER","synthetic",NOW));assertFalse(service.optOut(id,caseId,1).optedIn());status(HttpStatus.CONFLICT,()->service.context(id,caseId,4096));assertEquals(1,store.rows(key).size());}
    @Test void optOutWhenOperatorOff(){service.optIn(id,caseId,0,7);var off=new ConversationMemoryService(store,admission,false,clock);assertFalse(off.optOut(id,caseId,1).optedIn());}
    @Test void cutoffUsesConsentAndRetention(){store.policies.put(id,new MemoryStore.Policy(key,1,NOW.minusSeconds(864000),1));store.rows(key).add(new MemoryWindow.Entry(UUID.randomUUID(),"USER","expired",NOW.minusSeconds(86401)));store.rows(key).add(new MemoryWindow.Entry(UUID.randomUUID(),"USER","recent",NOW.minusSeconds(1)));var s=service.context(id,caseId,4096);assertEquals(1,s.window().messages().size());assertEquals(NOW.minusSeconds(86400),store.lastCutoff);assertEquals("UNTRUSTED_CONVERSATION_NOT_CASE_FACTS",s.trust());assertFalse(s.status().providerIntegration());}
    @Test void noPreConsentData(){service.optIn(id,caseId,0,7);store.rows(key).add(new MemoryWindow.Entry(UUID.randomUUID(),"USER","old",NOW.minusSeconds(1)));assertTrue(service.context(id,caseId,4096).window().messages().isEmpty());}
    @Test void concurrentConsentChangeFails(){service.optIn(id,caseId,0,7);store.changeOnRead=true;status(HttpStatus.CONFLICT,()->service.context(id,caseId,4096));}
    @Test void compareAndSetFailure(){store.failWrite=true;status(HttpStatus.CONFLICT,()->service.optIn(id,caseId,0,7));}
    @Test void badBudget(){service.optIn(id,caseId,0,7);status(HttpStatus.BAD_REQUEST,()->service.context(id,caseId,0));assertEquals(0,store.reads);}
    @Test void independentFakeStores(){var another=new FakeStore();assertTrue(another.find("owner",id).isEmpty());}
    @Test void secondCaseCannotReceiveFirstCaseMessages(){
        var otherId=UUID.randomUUID();var otherCase=UUID.randomUUID();var otherKey=new MemoryScope("owner",otherCase,otherId);
        store.policies.put(otherId,new MemoryStore.Policy(otherKey,1,NOW.minusSeconds(60),7));
        store.policies.put(id,new MemoryStore.Policy(key,1,NOW.minusSeconds(60),7));
        store.rows(key).add(new MemoryWindow.Entry(UUID.randomUUID(),"USER","first case",NOW));
        store.rows(otherKey).add(new MemoryWindow.Entry(UUID.randomUUID(),"USER","second case",NOW));
        assertEquals("second case",service.context(otherId,otherCase,4096).window().messages().getFirst().content());
        assertEquals("first case",service.context(id,caseId,4096).window().messages().getFirst().content());
    }
    @Test void nullCaseMustMatch(){status(HttpStatus.NOT_FOUND,()->service.status(id,null));}

    /** Test-only fixture, no Spring bean, database, network, or provider. */
    static final class FakeStore implements MemoryStore {
        final Map<UUID,Policy> policies=new HashMap<>(); final Map<MemoryScope,List<MemoryWindow.Entry>> messages=new HashMap<>();
        List<MemoryWindow.Entry> rows(MemoryScope key){return messages.computeIfAbsent(key,k->new ArrayList<>());}
        int reads,lookups,writes; boolean changeOnRead,failWrite; Instant lastCutoff;
        public Optional<Policy> find(String actor,UUID id){lookups++;return Optional.ofNullable(policies.get(id)).filter(p->p.scope().actor().equals(actor));}
        public boolean compareAndSet(Policy prev,Instant since,Integer days){if(failWrite||!prev.equals(policies.get(prev.scope().conversationId())))return false;writes++;policies.put(prev.scope().conversationId(),new Policy(prev.scope(),prev.revision()+1,since,days));return true;}
        public List<MemoryWindow.Entry> recent(Policy p,Instant cutoff,Instant asOf){reads++;lastCutoff=cutoff;if(changeOnRead)compareAndSet(p,null,null);return rows(p.scope()).stream().filter(r->!r.createdAt().isBefore(cutoff)&&!r.createdAt().isAfter(asOf)).sorted(java.util.Comparator.comparing(MemoryWindow.Entry::createdAt).reversed()).limit(33).toList();}
    }
}
