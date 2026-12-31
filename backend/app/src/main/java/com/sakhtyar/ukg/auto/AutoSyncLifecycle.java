package com.sakhtyar.ukg.auto;

import java.io.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.info.BuildProperties;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.core.env.Environment;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;
import static com.sakhtyar.ukg.auto.DraftGraph.*;

/** Local/dev only, after migrations and application-ready; no runtime build tools. */
@Component
@Profile("(local | development | dev) & !production & !prod & !server & !test")
public final class AutoSyncLifecycle implements AutoCloseable {
    private static final Logger LOG=LoggerFactory.getLogger(AutoSyncLifecycle.class);
    private final DataSource dataSource;private final Environment env;
    private final ObjectProvider<BuildProperties> build;
    private final ObjectProvider<StringRedisTemplate> redis;
    private final com.sakhtyar.config.GraphConnectivity graph;
    private volatile Neo4jDraftStore durable;
    private final org.springframework.beans.factory.ObjectProvider<io.micrometer.core.instrument.MeterRegistry> meters;
    private volatile EngineeringReadModel readModel=new EngineeringReadModel(java.time.Clock.systemUTC(),Duration.ofMinutes(15));
    private final java.util.concurrent.atomic.AtomicLong lastSuccessEpoch=new java.util.concurrent.atomic.AtomicLong();
    private final java.util.concurrent.atomic.AtomicLong retryCount=new java.util.concurrent.atomic.AtomicLong();
    private volatile boolean sourceChanged;
    private volatile long observedAt;
    private volatile int catalogFacts,catalogEdges;
    private volatile String startup="NOT_STARTED";
    private volatile String manifestState="NOT_CHECKED",manifestReason="NOT_CHECKED",manifestRevision="";
    private volatile String persistenceState="DISABLED";
    private final String processId=UUID.randomUUID().toString();
    private long lastManualRetryNanos;
    private volatile SyncCoordinator coordinator;
    private ScheduledExecutorService scheduler;
    private int failures;
    private PostgresCatalog.Result lastCatalogObservation;
    private DevSourceWatcher watcher;
    public AutoSyncLifecycle(DataSource dataSource,Environment env,ObjectProvider<BuildProperties> build,ObjectProvider<StringRedisTemplate> redis,com.sakhtyar.config.GraphConnectivity graph,org.springframework.beans.factory.ObjectProvider<io.micrometer.core.instrument.MeterRegistry> meters){
        this.dataSource=dataSource;this.env=env;this.build=build;this.redis=redis;this.graph=graph;this.meters=meters;
    }
    @EventListener(ApplicationReadyEvent.class)
    public synchronized void start(){
        if(coordinator!=null)return;
        if(!env.getProperty("app.ukg.auto02.enabled",Boolean.class,true)){startup="DISABLED";return;}
        try{
            int interval=env.getProperty("app.ukg.auto02.interval-seconds",Integer.class,300);
            int timeout=env.getProperty("app.ukg.auto02.timeout-seconds",Integer.class,180);
            int rows=env.getProperty("app.ukg.auto02.max-catalog-rows",Integer.class,50000);
            if(interval<30||interval>86400||timeout<10||timeout>600)throw new IllegalArgumentException();
            readModel=new EngineeringReadModel(java.time.Clock.systemUTC(),Duration.ofSeconds(Math.max(90L,3L*interval)));
            var collector=new PostgresCatalog(dataSource,env.getProperty("app.ukg.auto02.schema","public"),15,rows);
            String devRoot=env.getProperty("app.ukg.auto02.dev-root","");
            if(!devRoot.isBlank())watcher=new DevSourceWatcher(java.nio.file.Path.of(devRoot));
            else {
                var cwd=java.nio.file.Path.of(System.getProperty("user.dir","."));
                if(java.nio.file.Files.isRegularFile(cwd.resolve("backend/pom.xml"))&&java.nio.file.Files.isRegularFile(cwd.resolve("frontend/package.json"))) {
                    try{watcher=new DevSourceWatcher(cwd);}catch(IllegalArgumentException ignored){LOG.warn("UKG03_AUTO02 source=DEV_WATCH_UNAVAILABLE");}
                }
            }
            // Do not substitute an in-memory integrated store if durable storage is unavailable.
            Store store=new Store(){
                public void begin(long fence){throw new IllegalStateException("DURABLE_STORE_DISABLED");}
                public Snapshot current(){return null;}
                public boolean compareAndSet(Snapshot a,Snapshot b){return false;}
            };
            if(env.getProperty("app.ukg.auto03.enabled",Boolean.class,false)){
                persistenceState="CONFIGURED";
                try{
                    int retention=env.getProperty("app.ukg.auto03.max-snapshots",Integer.class,20);
                    durable=new Neo4jDraftStore(()->{
                        try{return graph.openLocalEngineeringDraftDriver();}
                        catch(IOException e){throw new IllegalStateException("GRAPH_CONNECTION",e);}
                    },"local",retention,env.getProperty("app.ukg.auto03.allow-schema",Boolean.class,false));
                    store=durable;
                }catch(RuntimeException e){persistenceState="BLOCKED";LOG.warn("UKG03_AUTO03 persistence=BLOCKED");}
            }
            coordinator=new SyncCoordinator(store,ttl->acquire(redis.getIfAvailable(),ttl),()->load(collector),Duration.ofSeconds(timeout),this::logStatus);
            scheduler=Executors.newSingleThreadScheduledExecutor(r->{var t=new Thread(r,"ukg-auto02-scheduler");t.setDaemon(true);return t;});
            startup="SCHEDULED";
            var registry=meters.getIfAvailable();
            if(registry!=null){
                registry.gauge("ukg.engineering.sync.backlog",this,x->x.coordinator!=null&&x.coordinator.busy()?1:0);
                registry.gauge("ukg.engineering.sync.last.success.epoch",lastSuccessEpoch);
                registry.gauge("ukg.engineering.sync.retries",retryCount);
                registry.gauge("ukg.engineering.sync.freshness.seconds",this,x->x.lastSuccessEpoch.get()==0?Double.NaN:Math.max(0,System.currentTimeMillis()/1000-x.lastSuccessEpoch.get()));
            }
            schedule(1,interval);
        }catch(RuntimeException e){startup="CONFIGURATION_BLOCKED";LOG.warn("UKG03_AUTO02 state=DEGRADED reason=CONFIGURATION");}
    }
    private Snapshot load(PostgresCatalog collector)throws Exception{
        var catalog=collector.collect();
        // Catalog-only observations remain separate from the integrated runtime snapshot.
        // This permits local startup schema monitoring even before a complete manifest is packaged.
        if(Thread.currentThread().isInterrupted())throw new InterruptedException();
        var previous=lastCatalogObservation;
        int added=0,modified=0,removed=0;
        for(var e:catalog.facts().entrySet()){
            Fact old=previous==null?null:previous.facts().get(e.getKey());
            if(old==null)added++;else if(!old.equals(e.getValue()))modified++;
        }
        if(previous!=null)for(String id:previous.facts().keySet())if(!catalog.facts().containsKey(id))removed++;
        lastCatalogObservation=catalog;catalogFacts=catalog.facts().size();catalogEdges=catalog.edges().size();observedAt=System.currentTimeMillis()/1000;
        LOG.info("UKG03_AUTO02 catalog=READ_ONLY_OBSERVED facts={} edges={} added={} modified={} removed={} persistence=MEMORY_ONLY",catalog.facts().size(),catalog.edges().size(),added,modified,removed);
        manifestState="CHECKING";manifestReason="CHECKING";manifestRevision="";
        BuildProperties b=build.getIfAvailable();
        if(b==null)throw rejected("BUILD_INFO_MISSING");
        try(InputStream in=AutoSyncLifecycle.class.getResourceAsStream("/META-INF/ukg/auto02.manifest")){
            if(in==null)throw rejected("MANIFEST_MISSING");
            String rev=b.get("sourceCommit"),bid=b.get("ukgBuildId"),sha=b.get("ukgManifestSha256");
            if(rev==null||!rev.matches("[0-9a-f]{40,64}")||bid==null||sha==null||!bid.matches("[0-9a-f]{64}")||!sha.matches("[0-9a-f]{64}"))throw rejected("BUILD_INFO_UNVERIFIED");
            BuildManifest.Loaded artifact;
            try{artifact=BuildManifest.read(in,rev,bid,sha);}
            catch(IOException|IllegalArgumentException ex){
                String code=ex.getMessage();
                throw rejected(code!=null&&Set.of("MANIFEST_HASH_OR_LIMIT","MANIFEST_ENCODING","MANIFEST_PROVENANCE","MANIFEST_ORDER_OR_LIMIT","DUPLICATE_FACT","DUPLICATE_EDGE","MANIFEST_ROW","EMPTY_MANIFEST","MANIFEST_EVIDENCE").contains(code)?code:"MANIFEST_INVALID");
            }
            if(durable!=null&&!artifact.evidenceSchema())throw rejected("MANIFEST_EVIDENCE_REQUIRED");
            Snapshot source=artifact.snapshot();
            if(durable!=null&&source.facts().values().stream().anyMatch(f->f.evidence()==null&&!f.kind().startsWith("EXPECTED_")))
                throw rejected("MANIFEST_EVIDENCE_INCOMPLETE");
            var facts=new HashMap<>(source.facts());var edges=new HashMap<>(source.edges());
            String artifactId=digest("SOURCE_ARTIFACT",rev,bid);
            if(facts.putIfAbsent(artifactId,new Fact(artifactId,"SOURCE_ARTIFACT",artifact.sourceHash(),VERSION,"SOURCE_EVIDENCE"))!=null)
                throw rejected("ARTIFACT_ID_COLLISION");
            for(var e:catalog.facts().entrySet())if(facts.putIfAbsent(e.getKey(),e.getValue())!=null)throw rejected("FACT_COLLISION");
            for(var e:catalog.edges().entrySet())if(edges.putIfAbsent(e.getKey(),e.getValue())!=null)throw rejected("EDGE_COLLISION");
            // Historical SQL name/version matching is a candidate, not schema equivalence.
            for(var f:source.facts().values())if(f.kind().startsWith("EXPECTED_")){
                String target=catalog.nameAliases().get(f.id());
                String id=digest("DRIFT_STATUS",f.id());
                String kind=target==null?"EXPECTED_NAME_UNMATCHED":"EXPECTED_NAME_MATCH";
                facts.put(id,new Fact(id,kind,digest(kind,f.id()),VERSION,"CANDIDATE"));
                var statusEdge=new Edge(f.id(),id,"CATALOG_NAME_COMPARISON","CANDIDATE");edges.put(statusEdge.id(),statusEdge);
                if(target!=null){var match=new Edge(f.id(),target,"CATALOG_NAME_CANDIDATE","CANDIDATE");edges.put(match.id(),match);}
            }
            Snapshot integrated=Snapshot.of(rev,facts,edges);
            manifestRevision=rev;manifestReason="VERIFIED";manifestState="VERIFIED";
            return integrated;
        }
    }
    private IOException rejected(String code){
        manifestReason=code;manifestState="REJECTED";manifestRevision="";
        LOG.warn("UKG03_AUTO04 manifest=REJECTED reason={}",code);
        return new IOException(code);
    }
    private void logStatus(SyncCoordinator.Status s){
        var c=coordinator;
        if(s.state()==SyncCoordinator.State.SUCCEEDED&&durable!=null&&c!=null&&c.lastSuccessful()!=null){
            persistenceState="ACTIVE";readModel.accept(c.lastSuccessful());if(sourceChanged)readModel.invalidate();lastSuccessEpoch.set(System.currentTimeMillis()/1000);
        }
        if(s.state()!=SyncCoordinator.State.SUCCEEDED){
            readModel.invalidate();
            if(durable!=null)persistenceState=!env.getProperty("app.ukg.graph.enabled",Boolean.class,false)
                ?"GRAPH_BOOTSTRAP_DISABLED":s.reason().equals("MANIFEST_REJECTED")?"WAITING_MANIFEST":"BLOCKED";
        }
        var registry=meters.getIfAvailable();
        if(registry!=null&&c!=null){
            registry.timer("ukg.engineering.sync.duration","result",s.state().name()).record(Duration.ofNanos(c.lastDurationNanos()));
            registry.counter("ukg.engineering.sync.outcome","result",s.state().name()).increment();
            if(s.reason().equals("LEASE_UNAVAILABLE"))registry.counter("ukg.engineering.sync.lock.contention").increment();
            registry.counter("ukg.engineering.sync.changes","kind","added").increment(s.added());
            registry.counter("ukg.engineering.sync.changes","kind","modified").increment(s.modified());
            registry.counter("ukg.engineering.sync.changes","kind","removed").increment(s.removed());
        }
        LOG.info("UKG03_AUTO02 state={} job={} reason={} added={} modified={} removed={} noOp={} persistence={} publicationAllowed=false",s.state(),s.job(),s.reason(),s.added(),s.modified(),s.removed(),s.noOp(),durable==null?"DISABLED":"NEO4J_DRAFT");
    }
    private synchronized void schedule(long delay,int interval){
        if(scheduler==null||scheduler.isShutdown())return;
        scheduler.schedule(()->{
            var c=coordinator;if(c==null)return;
            var s=c.status();
            if(s.state()==SyncCoordinator.State.DEGRADED||s.state()==SyncCoordinator.State.FAILED)failures=Math.min(failures+1,4);
            else if(s.state()==SyncCoordinator.State.SUCCEEDED)failures=0;
            if(watcher!=null)try{
                if(watcher.poll()){sourceChanged=true;readModel.invalidate();LOG.info("UKG03_AUTO02 source=DEV_DRAFT_CHANGED runtimeSnapshotUnchanged=true");}
            }catch(IOException|RuntimeException e){LOG.warn("UKG03_AUTO02 source=DEV_WATCH_BLOCKED");}
            if(c.submit()){if(failures>0)retryCount.incrementAndGet();}
            long backoff=Math.min(3600L,(long)interval*(1L<<failures));
            schedule(backoff+ThreadLocalRandom.current().nextLong(1,Math.max(2,interval/10)),interval);
        },delay,TimeUnit.SECONDS);
    }
    /** Dedicated Redis local lease namespace. Only draft eligibility is authorized, never graph publication. */
    private static SyncCoordinator.Lease acquire(StringRedisTemplate redis,Duration ttl){
        if(redis==null)return null;
        final String key="sakhtyar:ukg03:auto02:local:lease", fence="sakhtyar:ukg03:auto02:local:fence";
        var acquire=new DefaultRedisScript<Long>("if redis.call('exists',KEYS[1])==1 then return 0 end; local n=redis.call('incr',KEYS[2]); redis.call('psetex',KEYS[1],ARGV[2],ARGV[1]..':'..n); return n",Long.class);
        String owner=UUID.randomUUID().toString();
        Long n=redis.execute(acquire,List.of(key,fence),owner,Long.toString(ttl.toMillis()));
        if(n==null||n<=0)return null;
        String token=owner+":"+n;
        var verify=new DefaultRedisScript<Long>("if redis.call('get',KEYS[1])==ARGV[1] and redis.call('get',KEYS[2])==ARGV[2] then return 1 else return 0 end",Long.class);
        var release=new DefaultRedisScript<Long>("if redis.call('get',KEYS[1])==ARGV[1] then return redis.call('del',KEYS[1]) else return 0 end",Long.class);
        return new SyncCoordinator.Lease(){
            public boolean valid(){return Long.valueOf(1).equals(redis.execute(verify,List.of(key,fence),token,n.toString()));}
            public boolean authorize(String hash){return valid();}
            public long fence(){return n;}
            public void close(){try{redis.execute(release,List.of(key),token);}catch(RuntimeException ignored){/* expiry releases the lease */}}
        };
    }
    public synchronized SyncCoordinator.Status status(){return coordinator==null?new SyncCoordinator.Status(SyncCoordinator.State.DEGRADED,"","DISABLED_OR_UNAVAILABLE",0,0,0,false):coordinator.status();}
    EngineeringReadModel readModel(){return readModel;}
    public record Dashboard(String startup,SyncCoordinator.Status sync,EngineeringReadModel.State snapshots,boolean stale,
                     boolean sourceChanged,boolean persistenceEnabled,boolean retryAvailable,long lastSuccessEpoch,long catalogObservedEpoch,
                     Integer catalogFacts,Integer catalogEdges,boolean publicationAllowed,
                     String manifestState,String manifestReason,String manifestRevision,String persistenceState,String processId,
                     boolean localPublicationAllowed){}
    Dashboard dashboard(){
        var c=coordinator;var state=readModel.state();var st=status();boolean stale=state.stale()||sourceChanged||st.state()==SyncCoordinator.State.FAILED||st.state()==SyncCoordinator.State.DEGRADED;
        return new Dashboard(startup,st,state,stale,sourceChanged,durable!=null,c!=null&&!c.busy(),lastSuccessEpoch.get(),observedAt,observedAt==0?null:catalogFacts,observedAt==0?null:catalogEdges,false,
            manifestState,manifestReason,manifestRevision,persistenceState,processId,approved(state.current(),st,stale));
    }
    boolean approved(EngineeringReadModel.Version version){
        var state=readModel.state();
        return version!=null&&state.current()!=null&&version.snapshot().equals(state.current().snapshot())
            &&approved(version,status(),state.stale()||sourceChanged);
    }
    private boolean approved(EngineeringReadModel.Version v,SyncCoordinator.Status st,boolean stale){
        try{
            if(v==null||stale||sourceChanged||st.state()!=SyncCoordinator.State.SUCCEEDED||
               !"ACTIVE".equals(persistenceState)||!"VERIFIED".equals(manifestState)||
               !v.revision().equals(manifestRevision)||!env.getProperty("app.ukg.auto04.local-publication-enabled",Boolean.class,false))return false;
            return PublicationApproval.matches(env.getProperty("app.ukg.auto04.approval-file",""),
                 env.getProperty("app.ukg.auto04.approval-public-key",""),v.revision(),v.snapshot(),v.contentHash(),v.schemaHash(),java.time.Instant.now());
        }catch(RuntimeException invalidConfiguration){return false;}
    }
    synchronized boolean retry(){
        var c=coordinator;long now=System.nanoTime();
        if(c==null||c.busy()||(lastManualRetryNanos!=0&&now-lastManualRetryNanos<TimeUnit.SECONDS.toNanos(30)))return false;
        if(!c.submit())return false;
        lastManualRetryNanos=now;retryCount.incrementAndGet();
        LOG.info("UKG03_AUTO04 retry=QUEUED job={}",c.status().job());return true;
    }
    @jakarta.annotation.PreDestroy
    @Override public synchronized void close(){if(scheduler!=null)scheduler.shutdownNow();if(coordinator!=null)coordinator.close();if(durable!=null)durable.close();}
}
