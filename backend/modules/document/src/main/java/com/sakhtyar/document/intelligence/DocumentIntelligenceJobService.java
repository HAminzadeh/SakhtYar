package com.sakhtyar.document.intelligence;

import com.sakhtyar.audit.application.AuditService;
import com.sakhtyar.casefile.application.CaseAccessService;
import com.sakhtyar.casefile.application.CaseLifecycle;
import com.sakhtyar.casefile.domain.CaseRepository;
import com.sakhtyar.document.application.DocumentService;
import com.sakhtyar.document.domain.DocumentEntity;
import com.sakhtyar.document.domain.DocumentRepository;
import com.sakhtyar.document.intelligence.DocumentIntelligenceJobStore.Job;
import jakarta.annotation.PreDestroy;
import java.time.Instant;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Service
public class DocumentIntelligenceJobService {
    private final DocumentRepository documents;
    private final CaseRepository cases;
    private final CaseAccessService access;
    private final DocumentService documentService;
    private final DocumentIntelligenceJobStore jobs;
    private final DocumentIntelligenceProcess process;
    private final AuditService audit;
    private final TransactionTemplate tx;
    private final ObjectMapper mapper;
    private final ObjectProvider<UserDetailsService> identities;
    private final boolean enabled;
    private final String key;
    private final Set<UUID> scheduled=ConcurrentHashMap.newKeySet();
    private final ThreadPoolExecutor executor=new ThreadPoolExecutor(1,1,0,TimeUnit.SECONDS,new ArrayBlockingQueue<>(8),r->{
        Thread t=new Thread(r,"sakhtyar-document-review");t.setDaemon(true);return t;
    },new ThreadPoolExecutor.AbortPolicy());

    public DocumentIntelligenceJobService(DocumentRepository documents,CaseRepository cases,CaseAccessService access,
            DocumentService documentService,DocumentIntelligenceJobStore jobs,DocumentIntelligenceProcess process,
            AuditService audit,TransactionTemplate tx,ObjectMapper mapper,ObjectProvider<UserDetailsService> identities,
            @Value("${sakhtyar.ai.document.enabled:false}") boolean enabled,
            @Value("${sakhtyar.ai.document.draft-key:}") String key) {
        this.documents=documents;this.cases=cases;this.access=access;this.documentService=documentService;
        this.jobs=jobs;this.process=process;this.audit=audit;this.tx=tx;this.mapper=mapper;this.identities=identities;
        this.enabled=enabled;this.key=key;
    }
    public record JobView(UUID id,String status,long revision,int attempts,Instant updatedAt,Instant leaseUntil,String failureCode,String draftSha256,boolean retryable) { }
    public record Status(boolean enabled,boolean supported,JobView job) { }
    public record Draft(JsonNode draft,JsonNode review) { @Override public String toString(){return "DocumentDraft[redacted]";} }
    public record Review(Long revision,String draftSha256,String decision,String category,Map<String,String> corrections,boolean acknowledged) {
        @Override public String toString(){return "DocumentReview[redacted]";}
    }
    private static ResponseStatusException denied(){return new ResponseStatusException(HttpStatus.NOT_FOUND,"Document not found.");}
    private static ResponseStatusException conflict(){return new ResponseStatusException(HttpStatus.CONFLICT,"Document review state changed.");}
    private static ResponseStatusException invalid(){return new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid document intelligence request.");}
    private static ResponseStatusException unavailable(){return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"Local document intelligence unavailable.");}
    private String actor(boolean write) {
        Authentication auth=SecurityContextHolder.getContext().getAuthentication();
        if(auth==null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken || auth.getName()==null
            || auth.getName().isBlank() || auth.getName().length()>150 || auth.getAuthorities()==null
            || auth.getAuthorities().stream().anyMatch(a->"ROLE_TESTER".equals(a.getAuthority()))
            || auth.getAuthorities().stream().noneMatch(a->"DOCUMENT_READ".equals(a.getAuthority()))
            || (write && auth.getAuthorities().stream().noneMatch(a->"DOCUMENT_WRITE".equals(a.getAuthority())))) throw denied();
        return auth.getName();
    }
    private DocumentEntity authorize(UUID documentId,boolean write) {
        actor(write);
        DocumentEntity d=documents.findById(documentId).orElseThrow(DocumentIntelligenceJobService::denied);
        var c=cases.findById(d.getCaseId()).orElseThrow(DocumentIntelligenceJobService::denied);
        if(!"REAL".equals(c.getDataScope()))throw denied();
        access.requireRead(c);
        if(write){access.requireWrite(c);CaseLifecycle.requireEditable(c.getStatus(),c.getStatus());}
        return d;
    }
    private void ready(){if(!enabled)throw unavailable();try{process.requireReady();new DocumentDraftCrypto(key);}catch(RuntimeException ex){throw unavailable();}}
    private DocumentDraftCrypto crypto(){try{return new DocumentDraftCrypto(key);}catch(RuntimeException ex){throw unavailable();}}
    private boolean supported(DocumentEntity d) {
        try{DocumentIntelligenceRules.suffix(d.getContentType());DocumentIntelligenceRules.requireHash(d.getSha256());return d.getSizeBytes()>0 && d.getSizeBytes()<=DocumentIntelligenceRules.MAX_INPUT;}
        catch(IllegalArgumentException ex){return false;}
    }
    private static JobView view(Job j){
        return new JobView(j.id(),j.status(),j.revision(),j.attempts(),j.updatedAt(),j.leaseUntil(),j.failureCode(),j.draftHash(),
            DocumentIntelligenceRules.retryable(j.status(),j.failureCode(),j.attempts()) || ("RUNNING".equals(j.status()) && j.attempts()<3 && j.leaseUntil()!=null && j.leaseUntil().isBefore(Instant.now())));
    }
    public Status status(UUID documentId){
        DocumentEntity d=authorize(documentId,false);
        return new Status(enabled,supported(d),!enabled?null:jobs.current(d.getId(),d.getSha256(),actor(false)).map(DocumentIntelligenceJobService::view).orElse(null));
    }
    public JobView start(UUID documentId){
        DocumentEntity d=authorize(documentId,true);ready();if(!supported(d))throw invalid();String user=actor(true);
        Job j=tx.execute(s->{var existing=jobs.current(documentId,d.getSha256(),user);if(existing.isPresent())return existing.get();
            if(jobs.pending(user)>=20)throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,"Document queue limit reached.");
            Job x=jobs.create(documentId,d.getSha256(),user);audit.record("DOCUMENT_INTELLIGENCE",x.id(),"DOCUMENT_JOB_REQUESTED",Map.of("source","document","scope","REAL"));return x;});
        if(j==null)throw unavailable();schedule(j);return view(j);
    }
    private Job own(UUID doc,UUID id,boolean write){
        DocumentEntity d=authorize(doc,write);if(!enabled)throw unavailable();
        Job j=jobs.find(id,doc,actor(write)).orElseThrow(DocumentIntelligenceJobService::denied);
        if(!j.sourceHash().equals(d.getSha256()))throw conflict();return j;
    }
    private void revision(Job j,long revision){if(j.revision()!=revision)throw conflict();}
    public JobView resume(UUID doc,UUID id,long revision){
        Job j=own(doc,id,true);ready();revision(j,revision);
        if(!"QUEUED".equals(j.status()))tx.executeWithoutResult(s->{if(!jobs.resume(j))throw conflict();audit.record("DOCUMENT_INTELLIGENCE",j.id(),"DOCUMENT_JOB_RESUMED",Map.of("source","document","scope","REAL"));});
        Job fresh=own(doc,id,true);schedule(fresh);return view(fresh);
    }
    public JobView cancel(UUID doc,UUID id,long revision){
        Job j=own(doc,id,true);revision(j,revision);
        tx.executeWithoutResult(s->{if(!jobs.cancel(j))throw conflict();audit.record("DOCUMENT_INTELLIGENCE",j.id(),"DOCUMENT_JOB_CANCELLED",Map.of("source","document","scope","REAL"));});
        return view(own(doc,id,true));
    }
    private void schedule(Job j){
        if(!"QUEUED".equals(j.status())||!scheduled.add(j.id()))return;
        try{executor.execute(()->{try{run(j);}finally{scheduled.remove(j.id());SecurityContextHolder.clearContext();}});}
        catch(RejectedExecutionException ex){scheduled.remove(j.id());/* durable QUEUED; explicit resume after capacity becomes available */}
    }
    private void freshIdentity(String actor){
        // Resolve current account and current roles at execution, not persisted JWT or stale request credentials.
        UserDetailsService service=identities.getIfUnique();if(service==null)throw denied();
        var user=service.loadUserByUsername(actor);
        if(!user.isEnabled()||!user.isAccountNonExpired()||!user.isAccountNonLocked()||!user.isCredentialsNonExpired()||!actor.equals(user.getUsername()))throw denied();
        var context=SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(user.getUsername(),null,user.getAuthorities()));
        SecurityContextHolder.setContext(context);
    }
    private void run(Job queued){
        Job running=null;byte[] clear=null;
        try{
            if(!jobs.claim(queued))return;
            running=jobs.find(queued.id(),queued.documentId(),queued.actor()).orElse(null);
            if(running==null||!"RUNNING".equals(running.status())||running.attempts()!=queued.attempts()+1)return;
            Job attempt=running;
            freshIdentity(queued.actor());DocumentEntity d=authorize(queued.documentId(),true);ready();
            if(!d.getSha256().equals(queued.sourceHash())||!supported(d))throw new DocumentIntelligenceProcess.Failure("SOURCE_CHECKSUM_MISMATCH");
            audit.record("DOCUMENT_INTELLIGENCE",attempt.id(),"DOCUMENT_JOB_STARTED",Map.of("source","document","scope","REAL","attempts",attempt.attempts()));
            var object=documentService.download(d.getId());
            long[] nextAclCheck={System.nanoTime()+TimeUnit.SECONDS.toNanos(10)};
            try(var in=object.resource().getInputStream()){
                if(object.sizeBytes()!=d.getSizeBytes())throw new DocumentIntelligenceProcess.Failure("SOURCE_CHECKSUM_MISMATCH");
                clear=process.execute(in,d.getSizeBytes(),d.getSha256(),DocumentIntelligenceRules.suffix(d.getContentType()),()->{
                    if(!jobs.active(attempt))return false;
                    if(System.nanoTime()>=nextAclCheck[0]){
                        try{freshIdentity(attempt.actor());authorize(attempt.documentId(),true);}
                        catch(RuntimeException denied){throw new DocumentIntelligenceProcess.Failure("AUTHORIZATION_REVOKED");}
                        nextAclCheck[0]=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);
                    }
                    return true;
                });
            }
            validateDraft(clear,attempt.sourceHash());
            freshIdentity(queued.actor());DocumentEntity current=authorize(d.getId(),true);
            if(!current.getSha256().equals(attempt.sourceHash()))throw new DocumentIntelligenceProcess.Failure("SOURCE_CHECKSUM_MISMATCH");
            String hash=DocumentDraftCrypto.sha256(clear);byte[] encrypted=crypto().seal(clear,binding(attempt,"draft"));
            tx.executeWithoutResult(s->{if(jobs.finish(attempt,encrypted,hash))audit.record("DOCUMENT_INTELLIGENCE",attempt.id(),"DOCUMENT_DRAFT_READY",Map.of("source","document","scope","REAL"));});
        }catch(Exception ex){
            if(running!=null){Job failed=running;String code=ex instanceof DocumentIntelligenceProcess.Failure f?f.getMessage():
                ex instanceof ResponseStatusException r && r.getStatusCode().value()==503?"LOCAL_PROCESS_FAILED":
                ex instanceof org.springframework.security.core.userdetails.UsernameNotFoundException || ex instanceof ResponseStatusException?"AUTHORIZATION_REVOKED":"LOCAL_PROCESS_FAILED";
                if(!"CANCELLED".equals(code))try{tx.executeWithoutResult(s->{if(jobs.fail(failed,code))audit.recordAs("DOCUMENT_INTELLIGENCE",failed.id(),"DOCUMENT_JOB_FAILED",failed.actor(),Map.of("source","document","scope","REAL","reasonCode",code));});}
                catch(RuntimeException ignored){/* durable lease allows explicit recovery */}}
        }finally{if(clear!=null)Arrays.fill(clear,(byte)0);}
    }
    private String binding(Job j,String kind){return DocumentIntelligenceRules.binding(j.id(),j.documentId(),j.sourceHash(),kind);}
    JsonNode validateDraft(byte[] bytes,String sourceSha){
        try{
            JsonNode n=mapper.readTree(bytes);
            if(n==null||!n.isObject()||!DocumentIntelligenceRules.VERSION.equals(n.path("worker_version").asText())
                ||!"ai08-local-v1".equals(n.path("schema").asText())||!sourceSha.equals(n.path("source_sha256").asText())
                ||!"HUMAN_REVIEW_REQUIRED".equals(n.path("status").asText())||!n.path("verified").isBoolean()||n.path("verified").asBoolean()
                ||!n.path("publication_allowed").isBoolean()||n.path("publication_allowed").asBoolean()
                ||!n.path("pages").isArray()||n.path("pages").size()==0||n.path("pages").size()>100)throw invalid();
            if(!n.path("owner").isNull()||!n.path("date").isNull()||!n.path("category").isNull()||!n.path("legal_conclusion").isNull()||!n.path("authenticity").isNull())throw invalid();
            java.util.Set<String> pageIds=new java.util.HashSet<>();int totalChars=0;
            for(JsonNode p:n.path("pages")){
                var number=p.path("page");String method=p.path("method").asText();
                if((!number.isNull()&&(!number.isIntegralNumber()||number.asInt()<1||number.asInt()>100))||!pageIds.add(number.toString())
                    ||!p.path("raw").isTextual()||!p.path("normalized").isTextual()||!p.path("flags").isArray()
                    ||!Set.of("PDF_NATIVE","OCR","OCR_REQUIRED","OCR_FAILED","UTF8_TEXT","DOCX_TEXT").contains(method))throw invalid();
                totalChars+=p.path("raw").asText().length();if(totalChars>1_000_000)throw invalid();
                if(number.isNull()!=method.equals("DOCX_TEXT"))throw invalid();
            }
            // Evidence offsets are Unicode code points in Python. Validate using code-point offsets, not UTF-16 indices.
            for(String collection:java.util.List.of("measurements","references","typed_fields","contract_candidates")){
                JsonNode rows=n.path(collection);if(!rows.isArray()||rows.size()>1000)throw invalid();
                for(JsonNode row:rows){
                    if(!row.path("start").isIntegralNumber()||!row.path("end").isIntegralNumber()||!row.path("quote").isTextual()
                        ||!"PROPOSED".equals(row.path("status").asText()))throw invalid();
                    JsonNode page=null;
                    for(JsonNode p:n.path("pages"))if(p.path("page").equals(row.path("page"))){if(page!=null)throw invalid();page=p;}
                    if(page==null||!page.path("raw").isTextual()||!page.path("method").asText().equals(row.path("method").asText()))throw invalid();
                    String raw=page.path("raw").asText();int start=row.path("start").asInt(-1),end=row.path("end").asInt(-1);
                    if(start<0||end<=start||end>raw.codePointCount(0,raw.length())||!raw.substring(raw.offsetByCodePoints(0,start),raw.offsetByCodePoints(0,end)).equals(row.path("quote").asText()))throw invalid();
                }
            }
            return n;
        }catch(Exception ex){throw new DocumentIntelligenceProcess.Failure("RESULT_INVALID");}
    }
    public Draft draft(UUID doc,UUID id){
        Job j=own(doc,id,false);var p=jobs.payload(j).orElseThrow(DocumentIntelligenceJobService::conflict);
        byte[] raw=null,review=null;
        try{raw=crypto().open(p.draft(),binding(j,"draft"),p.draftHash());JsonNode n=validateDraft(raw,j.sourceHash());
            JsonNode reviewed=null;if(p.review()!=null){review=crypto().open(p.review(),binding(j,"review"),p.reviewHash());reviewed=mapper.readTree(review);}
            return new Draft(n,reviewed);
        }catch(Exception ex){throw unavailable();}finally{if(raw!=null)Arrays.fill(raw,(byte)0);if(review!=null)Arrays.fill(review,(byte)0);}
    }
    public JobView review(UUID doc,UUID id,Review r){
        if(r==null||r.revision()==null||!r.acknowledged())throw invalid();Job j=own(doc,id,true);revision(j,r.revision());
        if(!"REVIEW_REQUIRED".equals(j.status())||j.draftHash()==null||!j.draftHash().equals(r.draftSha256()))throw conflict();
        String status;Map<String,String> corrections;
        try{status=DocumentIntelligenceRules.decision(r.decision());corrections=DocumentIntelligenceRules.corrections(r.corrections());
            if(r.category()==null||!DocumentIntelligenceRules.CATEGORIES.contains(r.category())||corrections.getOrDefault("note","").strip().length()<12)throw invalid();
        }catch(IllegalArgumentException ex){throw invalid();}
        // Decrypt and validate the exact draft prior to accepting a decision tied to its hash.
        draft(doc,id);byte[] raw=null;
        try{raw=mapper.writeValueAsBytes(Map.of("decision",r.decision(),"category",r.category(),"corrections",corrections,
                "draft_sha256",j.draftHash(),"publication_allowed",false,"status","REVIEWED_DRAFT_ONLY"));
            if(raw.length>64000)throw invalid();String hash=DocumentDraftCrypto.sha256(raw);byte[] encrypted=crypto().seal(raw,binding(j,"review"));
            tx.executeWithoutResult(s->{if(!jobs.review(j,status,encrypted,hash))throw conflict();audit.record("DOCUMENT_INTELLIGENCE",j.id(),"DOCUMENT_DRAFT_REVIEWED",Map.of("source","document","scope","REAL","decision",status));});
        }finally{if(raw!=null)Arrays.fill(raw,(byte)0);}
        return view(own(doc,id,true));
    }
    @PreDestroy public void stop(){executor.shutdownNow();}
}
