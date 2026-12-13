package com.sakhtyar.knowledge.application;

import com.sakhtyar.audit.application.AuditService;
import com.sakhtyar.document.intelligence.DocumentDraftCrypto;
import com.sakhtyar.document.intelligence.DocumentIntelligenceProcess;
import com.sakhtyar.document.intelligence.DocumentIntelligenceRules;
import jakarta.annotation.PreDestroy;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Bounded public-only preparation queue. Expert preview and a second hash-bound action are mandatory before staging. */
@Service
public class PublicDocumentIntelligenceService {
    private final DocumentIntelligenceProcess process;
    private final KnowledgeAiImportService intake;
    private final ObjectMapper mapper;
    private final ObjectProvider<UserDetailsService> identities;
    private final AuditService audit;
    private final TransactionTemplate tx;
    private final java.util.concurrent.ScheduledExecutorService expiry=java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r->{Thread t=new Thread(r,"sakhtyar-public-review-expiry");t.setDaemon(true);return t;});
    private final boolean enabled;
    private final Map<UUID,Task> tasks=new HashMap<>();
    private final ThreadPoolExecutor executor=new ThreadPoolExecutor(1,1,0,TimeUnit.SECONDS,new ArrayBlockingQueue<>(1),r->{Thread t=new Thread(r,"sakhtyar-public-review");t.setDaemon(true);return t;},new ThreadPoolExecutor.AbortPolicy());
    private static final int CAPACITY=8;
    private static final long TTL_SECONDS=900;
    private static final class Task {
        final UUID id=UUID.randomUUID();final String actor,sourceHash;final PublicDocumentReviewBundle.Metadata meta;
        volatile String status="QUEUED";volatile Instant expires=Instant.now().plusSeconds(TTL_SECONDS);
        byte[] source,draft,bundle;String bundleHash;Map<String,Object> result;
        Task(String actor,String sha,PublicDocumentReviewBundle.Metadata meta,byte[] source){this.actor=actor;this.sourceHash=sha;this.meta=meta;this.source=source;}
        void wipe(){if(source!=null)Arrays.fill(source,(byte)0);source=null;if(draft!=null)Arrays.fill(draft,(byte)0);if(bundle!=null)Arrays.fill(bundle,(byte)0);draft=null;bundle=null;}
    }
    public record View(UUID id,String status,String sourceSha256,String bundleSha256,Instant expiresAt,Map<String,Object> importResult){}
    public record Preview(View job,JsonNode draft){@Override public String toString(){return "PublicPreview[redacted]";}}
    public PublicDocumentIntelligenceService(DocumentIntelligenceProcess process,KnowledgeAiImportService intake,ObjectMapper mapper,
            ObjectProvider<UserDetailsService> identities,AuditService audit,TransactionTemplate tx,@Value("${sakhtyar.ai.document.public-intake-enabled:false}")boolean enabled){
        this.process=process;this.intake=intake;this.mapper=mapper;this.identities=identities;this.audit=audit;this.tx=tx;this.enabled=enabled;
        if(enabled)expiry.scheduleWithFixedDelay(this::prune,60,60,TimeUnit.SECONDS);
    }
    private static ResponseStatusException denied(){return new ResponseStatusException(HttpStatus.NOT_FOUND,"Public review job not found.");}
    private static ResponseStatusException invalid(){return new ResponseStatusException(HttpStatus.BAD_REQUEST,"Public native PDF and explicit public-source attestation required.");}
    private static ResponseStatusException conflict(){return new ResponseStatusException(HttpStatus.CONFLICT,"Public review state changed.");}
    private static ResponseStatusException unavailable(){return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"Local public document intake unavailable.");}
    private String actor(){var a=SecurityContextHolder.getContext().getAuthentication();
        if(a==null||!a.isAuthenticated()||a instanceof AnonymousAuthenticationToken||a.getName()==null||a.getName().isBlank()||a.getName().length()>150||a.getAuthorities()==null
           ||a.getAuthorities().stream().anyMatch(x->"ROLE_TESTER".equals(x.getAuthority()))||a.getAuthorities().stream().noneMatch(x->"USER_MANAGE".equals(x.getAuthority())))throw denied();return a.getName();}
    public boolean enabled(){actor();return enabled;}
    private void ready(){if(!enabled)throw unavailable();try{process.requireReady();}catch(RuntimeException ex){throw unavailable();}}
    private void fresh(String actor){var service=identities.getIfUnique();if(service==null)throw denied();var user=service.loadUserByUsername(actor);
        if(!user.isEnabled()||!user.isAccountNonExpired()||!user.isAccountNonLocked()||!user.isCredentialsNonExpired()||!actor.equals(user.getUsername()))throw denied();
        var context=SecurityContextHolder.createEmptyContext();context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(user.getUsername(),null,user.getAuthorities()));SecurityContextHolder.setContext(context);actor();}
    private static View view(Task t){return new View(t.id,t.status,t.sourceHash,t.bundleHash,t.expires,t.result);}
    private synchronized void prune(){var now=Instant.now();var it=tasks.values().iterator();while(it.hasNext()){Task t=it.next();synchronized(t){
        if(t.expires.isBefore(now)&&!java.util.Set.of("QUEUED","RUNNING","STAGING").contains(t.status)){t.wipe();it.remove();}}}}
    private synchronized Task own(UUID id){String actor=actor();if(!enabled)throw unavailable();prune();Task t=tasks.get(id);if(t==null||!t.actor.equals(actor))throw denied();return t;}
    public View submit(MultipartFile file,String title,String reference,String category,boolean attested){
        String actor=actor();ready();if(!attested||file==null||file.isEmpty()||file.getSize()>DocumentIntelligenceRules.MAX_INPUT||!"application/pdf".equalsIgnoreCase(file.getContentType()))throw invalid();
        PublicDocumentReviewBundle.Metadata meta;try{meta=new PublicDocumentReviewBundle.Metadata(title,reference,category);}catch(IllegalArgumentException ex){throw invalid();}
        byte[] data;try(var in=file.getInputStream()){data=in.readNBytes((int)DocumentIntelligenceRules.MAX_INPUT+1);}catch(IOException ex){throw invalid();}
        if(data.length!=file.getSize()||data.length<5||data.length>DocumentIntelligenceRules.MAX_INPUT||data[0]!='%'||data[1]!='P'||data[2]!='D'||data[3]!='F'||data[4]!='-'){Arrays.fill(data,(byte)0);throw invalid();}
        String sha=DocumentDraftCrypto.sha256(data);Task task;
        synchronized(this){prune();for(Task t:tasks.values())if(t.actor.equals(actor)&&t.sourceHash.equals(sha)&&t.meta.equals(meta)&&!"FAILED".equals(t.status)){Arrays.fill(data,(byte)0);synchronized(t){return view(t);}}
            if(tasks.size()>=CAPACITY){Arrays.fill(data,(byte)0);throw unavailable();}task=new Task(actor,sha,meta,data);tasks.put(task.id,task);}
        try{executor.execute(()->run(task));}catch(RejectedExecutionException ex){synchronized(this){tasks.remove(task.id);}Arrays.fill(data,(byte)0);throw unavailable();}
        synchronized(task){return view(task);}
    }
    private void run(Task t){byte[] data=null,clear=null,bundle=null;
        try{fresh(t.actor);synchronized(t){if(!"QUEUED".equals(t.status))return;data=t.source;t.source=null;t.status="RUNNING";}
            if(data==null)throw unavailable();
            clear=process.execute(new ByteArrayInputStream(data),data.length,t.sourceHash,".pdf",()->"RUNNING".equals(t.status));
            bundle=PublicDocumentReviewBundle.build(mapper,clear,t.sourceHash,t.meta);fresh(t.actor);
            synchronized(t){if(!"RUNNING".equals(t.status))return;t.draft=clear;clear=null;t.bundle=bundle;bundle=null;t.bundleHash=DocumentDraftCrypto.sha256(t.bundle);t.status="READY";t.expires=Instant.now().plusSeconds(TTL_SECONDS);}
        }catch(Exception ex){synchronized(t){if(!"CANCELLED".equals(t.status)){t.status="FAILED";t.wipe();t.expires=Instant.now().plusSeconds(TTL_SECONDS);}}}
        finally{if(data!=null)Arrays.fill(data,(byte)0);if(clear!=null)Arrays.fill(clear,(byte)0);if(bundle!=null)Arrays.fill(bundle,(byte)0);SecurityContextHolder.clearContext();}
    }
    public View status(UUID id){Task t=own(id);synchronized(t){return view(t);}}
    public Preview preview(UUID id){Task t=own(id);synchronized(t){if(!"READY".equals(t.status)||t.draft==null)throw conflict();return new Preview(view(t),mapper.readTree(t.draft));}}
    public View cancel(UUID id){Task t=own(id);synchronized(t){if(!java.util.Set.of("QUEUED","RUNNING","READY").contains(t.status))throw conflict();t.status="CANCELLED";t.wipe();return view(t);}}
    public View stage(UUID id,String expectedBundleSha,boolean attested){
        Task t=own(id);if(!attested)throw invalid();
        synchronized(t){if("STAGED".equals(t.status)&&t.bundleHash.equals(expectedBundleSha))return view(t);
            if(!"READY".equals(t.status)||t.bundleHash==null||!t.bundleHash.equals(expectedBundleSha)||t.bundle==null)throw conflict();t.status="STAGING";}
        try {
            // The existing importer owns atomic staging and archive hash dedup. It never publishes here.
            Map<String,Object> result=tx.execute(s->{var imported=intake.upload(new InMemoryZip(t.bundle),actor());
                audit.record("DOCUMENT_INTELLIGENCE",t.id,"PUBLIC_DOCUMENT_STAGED",Map.of("source","document","scope","PUBLIC"));return imported;});
            synchronized(t){t.result=Map.copyOf(result);t.status="STAGED";t.wipe();t.expires=Instant.now().plusSeconds(TTL_SECONDS);}
            synchronized(t){return view(t);}
        }catch(RuntimeException ex){synchronized(t){t.status="READY";}throw new ResponseStatusException(HttpStatus.CONFLICT,"Public staging failed; inspect existing review queue before retry.");}
    }
    private static final class InMemoryZip implements MultipartFile {
        private final byte[] bytes;InMemoryZip(byte[] bytes){this.bytes=bytes;}
        public String getName(){return "file";}public String getOriginalFilename(){return "ai08-public-review.zip";}public String getContentType(){return "application/zip";}
        public boolean isEmpty(){return bytes.length==0;}public long getSize(){return bytes.length;}public byte[] getBytes(){return bytes.clone();}
        public InputStream getInputStream(){return new ByteArrayInputStream(bytes);}public void transferTo(File dest)throws IOException{throw new IOException("NO_DISK_TRANSFER");}
    }
    @PreDestroy public synchronized void stop(){expiry.shutdownNow();executor.shutdownNow();for(Task t:tasks.values())synchronized(t){t.status="CANCELLED";t.wipe();}tasks.clear();}
}
