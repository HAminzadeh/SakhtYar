package com.sakhtyar.knowledge.rag;

import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;
import static com.sakhtyar.knowledge.rag.RagTestFixture.*;

class Ai06RagServiceTest {
    private static class Fake implements RagService.Source {
        int reads,metadata,audits;
        Runnable during=()->{};
        Optional<String> version=Optional.empty();
        boolean auditFailure;
        final AtomicLong nanos=new AtomicLong();
        @Override public List<RagEvidence.Candidate> read(RagRequest request,LocalDate date,Instant observedAt){reads++;during.run();return List.of(floors());}
        @Override public Optional<String> vectorExtensionVersion(){metadata++;return version;}
        RagService service(boolean enabled){return new RagService(this,(r,c,s,n,d)->{audits++;if(auditFailure)throw new IllegalStateException("private error");check(r.equals(RELEASE));check(c!=null);},enabled,Clock.fixed(NOW,ZoneOffset.UTC),nanos::get);}
    }
    static void login(String... authorities){SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated("synthetic-admin","",Arrays.stream(authorities).map(SimpleGrantedAuthority::new).toList()));}
    static void admin(){login("ROLE_ADMIN","USER_MANAGE");}
    static void inContext(Runnable r){try{SecurityContextHolder.clearContext();r.run();}finally{SecurityContextHolder.clearContext();Thread.interrupted();}}
    @Test void anonymousDeniedBeforeRead(){inContext(()->{Fake f=new Fake();throwsType(AccessDeniedException.class,()->f.service(true).search(request("طبقه")));equal(0,f.reads);});}
    @Test void managerWithoutAdminDenied(){inContext(()->{login("USER_MANAGE");Fake f=new Fake();throwsType(AccessDeniedException.class,()->f.service(true).search(request("طبقه")));equal(0,f.reads);});}
    @Test void adminWithoutPermissionDenied(){inContext(()->{login("ROLE_ADMIN");Fake f=new Fake();throwsType(AccessDeniedException.class,()->f.service(true).search(request("طبقه")));equal(0,f.reads);});}
    @Test void testerDeniedEvenWithAdmin(){inContext(()->{login("ROLE_ADMIN","USER_MANAGE","ROLE_TESTER");Fake f=new Fake();throwsType(AccessDeniedException.class,()->f.service(true).search(request("طبقه")));equal(0,f.reads);});}
    @Test void disabledFailsClosed(){inContext(()->{admin();Fake f=new Fake();equal("RAG_DISABLED",throwsType(ResponseStatusException.class,()->f.service(false).search(request("طبقه"))).getReason());equal(0,f.reads);});}
    @Test void authorizedReadAudited(){inContext(()->{admin();Fake f=new Fake();var r=f.service(true).search(request("طبقه"));equal(RagRetriever.Status.EVIDENCE_FOR_REVIEW,r.result().status());check(r.correlationId()!=null);equal(1,f.reads);equal(1,f.audits);});}
    @Test void authenticationChangeDiscardsResult(){inContext(()->{admin();Fake f=new Fake();f.during=Ai06RagServiceTest::admin;throwsType(AccessDeniedException.class,()->f.service(true).search(request("طبقه")));equal(0,f.audits);});}
    @Test void deadlineDiscardsResult(){inContext(()->{admin();Fake f=new Fake();f.during=()->f.nanos.set(Duration.ofSeconds(9).toNanos());equal("RAG_DEADLINE_EXCEEDED",throwsType(ResponseStatusException.class,()->f.service(true).search(request("طبقه"))).getReason());equal(0,f.audits);});}
    @Test void interruptDeniedBeforeRead(){inContext(()->{admin();Fake f=new Fake();Thread.currentThread().interrupt();equal("RAG_CANCELLED",throwsType(ResponseStatusException.class,()->f.service(true).search(request("طبقه"))).getReason());equal(0,f.reads);});}
    @Test void auditFailureDiscardsResult(){inContext(()->{admin();Fake f=new Fake();f.auditFailure=true;equal("RAG_AUDIT_UNAVAILABLE",throwsType(ResponseStatusException.class,()->f.service(true).search(request("طبقه"))).getReason());equal(1,f.reads);equal(1,f.audits);});}
    @Test void sqlFailureNoRetryOrRawError(){inContext(()->{admin();Fake f=new Fake();f.during=()->{throw new DataAccessResourceFailureException("private sql data");};equal("RAG_SOURCE_UNAVAILABLE",throwsType(ResponseStatusException.class,()->f.service(true).search(request("طبقه"))).getReason());equal(1,f.reads);equal(1,f.audits);});}
    @Test void capacityRejectsConcurrentNestedRead(){inContext(()->{admin();Fake f=new Fake();RagService s=f.service(true);f.during=()->equal("RAG_CAPACITY_EXHAUSTED",throwsType(ResponseStatusException.class,()->s.search(request("طبقه"))).getReason());s.search(request("طبقه"));equal(1,f.reads);});}
    @Test void extensionStatusWhenDisabled(){inContext(()->{admin();Fake f=new Fake();f.version=Optional.of("0.8.0");var s=f.service(false).status();check(s.pgvectorInstalled());equal("0.8.0",s.pgvectorVersion());check(!s.semanticEmbeddingEnabled());check(!s.persistentIndexEnabled());check(!s.adminRetrievalEnabled());equal(0,f.reads);equal(1,f.metadata);});}
    @Test void extensionNotInstalled(){inContext(()->{admin();Fake f=new Fake();check(!f.service(true).status().pgvectorInstalled());});}
    @Test void statusDeniedToTester(){inContext(()->{login("ROLE_ADMIN","USER_MANAGE","ROLE_TESTER");Fake f=new Fake();throwsType(AccessDeniedException.class,()->f.service(true).status());equal(0,f.metadata);});}
}
