package com.sakhtyar.agents.provider;

import com.sakhtyar.airuntime.api.ChatFailure;
import com.sakhtyar.agentcontracts.AiInteractionRecorderPort;
import java.time.Instant;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.Semaphore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;
import static com.sakhtyar.agents.provider.AiRoutingPolicy.*;

@Service
public class AiGateway {
    private static final System.Logger LOG=System.getLogger(AiGateway.class.getName());
    private final JdbcTemplate jdbc;
    private final AiModelRegistry registry;
    private final AiRoutingCatalog catalog;
    private volatile com.sakhtyar.agents.core.AgentMeters meters=com.sakhtyar.agents.core.AgentMeters.disabled();
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    void setMeterRegistry(io.micrometer.core.instrument.MeterRegistry registry){meters=new com.sakhtyar.agents.core.AgentMeters(registry);}
    private final ObjectMapper json=new ObjectMapper();
    // One in-flight request per application instance. No unbounded queue or worker thread.
    private final Semaphore capacity=new Semaphore(1,true);
    private final AiCircuitGate circuit=new AiCircuitGate(System::nanoTime);
    private volatile AiInteractionRecorderPort interactionHistory;

    @org.springframework.beans.factory.annotation.Autowired(required=false)
    void setInteractionHistory(AiInteractionRecorderPort recorder){interactionHistory=recorder;}

    public AiGateway(JdbcTemplate jdbc, AiModelRegistry registry) {
        this.jdbc=jdbc; this.registry=registry; this.catalog=new AiRoutingCatalog(jdbc);
    }

    public Optional<GatewayExecution> generate(String agent,AiModelProvider.AiModelRequest request) {
        var admission=AiExecutionAdmission.capture();
        admission.requireModelUse();
        if(!registry.isEnabled()) return Optional.empty();
        if(agent==null || !agent.matches("[A-Za-z0-9_-]{1,64}") || request==null)
            throw new IllegalArgumentException("AI_INVALID_REQUEST");
        if(!capacity.tryAcquire()) throw new IllegalStateException("AI_CAPACITY_EXHAUSTED");
        try {
            var result=execute(agent,request,admission);
            admission.requireUnchanged();
            return result;
        }
        finally { capacity.release(); }
    }

    private Optional<GatewayExecution> execute(String agent,AiModelProvider.AiModelRequest request,AiExecutionAdmission admission) {
        UUID correlation=com.sakhtyar.agents.core.AgentTraceContext.correlationOrNew(); long started=System.nanoTime();
        AiBudgetAdmission.requireNoUnimplementedLimits(jdbc);
        admission.requireUnchanged();
        long input=estimateInput(request);
        String promptFingerprint=promptFingerprint(request);
        admission.requireUnchanged();
        var configured=catalog.route(agent);
        admission.requireUnchanged();
        var active=configured.isEmpty()?registry.activeProvider():Optional.<AiModelProvider>empty();
        admission.requireUnchanged();
        if(configured.isEmpty() && active.isEmpty()) return Optional.empty();
        Route route=configured.orElseGet(()->defaultRoute(active.orElseThrow().providerId()));
        // Explicit disabled/unsupported/empty routes must never fall back to the default.
        List<Target> targets=order(route,correlation,false);
        Set<String> attempted=new HashSet<>();
        boolean previousUnavailable=false, backoffPending=false; RuntimeException last=null;
        for(Target target:targets) {
            admission.requireUnchanged(); if(!registry.isEnabled()) return Optional.empty();
            if(backoffPending) {
                AiFallbackBackoff.pause(correlation,()->route.deadlineMs()-elapsed(started));
                admission.requireUnchanged(); if(!registry.isEnabled())return Optional.empty();
                backoffPending=false;
            }
            long remaining=route.deadlineMs()-elapsed(started);
            if(remaining<=0) throw new IllegalStateException("AI_REQUEST_DEADLINE");
            var candidate=registry.provider(target.provider());
            if(candidate.isEmpty()){previousUnavailable=true;continue;}
            AiModelProvider provider=candidate.get();
            var runtime=provider.routingProfile().orElse(null);
            if(runtime==null || !Objects.equals(provider.modelId(),runtime.model())){previousUnavailable=true;continue;}
            admission.requireUnchanged();
            var model=catalog.model(target,runtime.model()).orElse(null);
            admission.requireUnchanged();
            Decision decision=evaluate(route,target,runtime,model,input,remaining);
            if(decision!=Decision.ELIGIBLE){previousUnavailable=true;continue;}
            String key=provider.providerId().trim().toLowerCase(Locale.ROOT)+"/"+runtime.model();
            // Same actual provider/model cannot be called twice even when catalogue IDs differ.
            if(!attempted.add(key) || !circuit.permits(key)){previousUnavailable=true;continue;}
            boolean fallback=previousUnavailable || target.kind()==Kind.FALLBACK;
            UUID attempt=UUID.randomUUID(); long attemptStart=System.nanoTime();
            Instant attemptStartedAt=Instant.now();
            AiModelProvider.AiModelResponse response;
            try {
                admission.requireUnchanged();
                if(!registry.isEnabled())return Optional.empty();
                boolean available=provider.available();
                admission.requireUnchanged();
                if(!registry.isEnabled())return Optional.empty();
                if(!available){
                    circuit.transientFailure(key);previousUnavailable=true;continue;
                }
                admission.requireUnchanged();if(!registry.isEnabled())return Optional.empty();
                if(elapsed(started)>=route.deadlineMs())throw new IllegalStateException("AI_REQUEST_DEADLINE");
                AiBudgetAdmission.requireNoUnimplementedLimits(jdbc);
                admission.requireUnchanged();
                if(!registry.isEnabled())return Optional.empty();
                requireSameConfiguration(agent,configured,route,target,provider,runtime,model,admission);
                AiBudgetAdmission.requireNoUnimplementedLimits(jdbc);
                admission.requireUnchanged();
                if(!registry.isEnabled())return Optional.empty();
                if(elapsed(started)>=route.deadlineMs())throw new IllegalStateException("AI_REQUEST_DEADLINE");
                response=ModelInvocationPermit.invoke(provider,request,()->{
                    admission.requireUnchanged();if(!registry.isEnabled())throw new SecurityException("AI_DISABLED");
                },()->provider.generate(request));
            }catch(RuntimeException ex){
                // Do not write usage or retry under a changed or cancelled caller.
                admission.requireUnchanged();
                failure(correlation,attempt,agent,provider,fallback,attemptStart,ex);
                trace(correlation,attempt,target.kind(),fallback,"FAILED",elapsed(attemptStart));
                recordInteraction(correlation,attempt,agent,provider.providerId(),provider.modelId(),target.kind().name(),fallback,"FAILED",attempt,promptFingerprint,errorCode(ex),attemptStartedAt,elapsed(attemptStart));
                meters.usageEvidence(null,null);
                admission.requireUnchanged();
                if(!transientFailure(provider,ex) || Thread.currentThread().isInterrupted())throw ex;
                circuit.transientFailure(key);last=ex;previousUnavailable=true;backoffPending=true;continue;
            }
            // Do not put persistence, validation or post-call admission in the fallback catch.
            // A completed invocation must never repeat because of an audit or policy failure.
            admission.requireUnchanged();
            circuit.success(key);
            try {
                admission.requireUnchanged();if(!registry.isEnabled())throw new SecurityException("AI_DISABLED");
                requireSameConfiguration(agent,configured,route,target,provider,runtime,model,admission);
                AiBudgetAdmission.requireNoUnimplementedLimits(jdbc);
                admission.requireUnchanged();if(!registry.isEnabled())throw new SecurityException("AI_DISABLED");
                if(response==null || !responseModelMatches(runtime.model(),response.model()) || response.text()==null || response.text().isBlank() || response.structuredData()==null
                        || response.inputTokens()<0 || response.outputTokens()<0 || response.outputTokens()>runtime.maxOutputTokens()
                        || response.inputTokens()>effectiveContext(runtime,model) || response.outputTokens()>effectiveContext(runtime,model)-response.inputTokens())
                    throw new IllegalStateException("AI_RESPONSE_CONTRACT_VIOLATION");
                com.sakhtyar.airuntime.api.ModelPayloadGuard.result(response.text(),response.structuredData());
                if(elapsed(started)>route.deadlineMs())throw new IllegalStateException("AI_REQUEST_DEADLINE");
            }catch(RuntimeException ex){
                admission.requireUnchanged();
                rejectedResponse(correlation,attempt,agent,provider,fallback,attemptStart,ex,response);
                trace(correlation,attempt,target.kind(),fallback,"REJECTED",elapsed(attemptStart));
                recordInteraction(correlation,attempt,agent,provider.providerId(),response==null?provider.modelId():response.model(),target.kind().name(),fallback,"REJECTED",attempt,promptFingerprint,errorCode(ex),attemptStartedAt,elapsed(attemptStart));
                meters.usageEvidence(null,null);throw ex;
            }
            admission.requireUnchanged();
            long ms=elapsed(attemptStart);
            jdbc.update("insert into ai_usage_event(id,agent_code,provider_code,model_code,success,fallback_used,latency_ms,input_tokens,output_tokens,observed_at,correlation_id) values(?,?,?,?,true,?,?,?,?,now(),?)",
                    attempt,agent,provider.providerId(),response.model(),fallback,ms,response.inputTokens(),response.outputTokens(),correlation.toString());
            admission.requireUnchanged();
            trace(correlation,attempt,target.kind(),fallback,"SUCCESS",ms);
            recordInteraction(correlation,attempt,agent,provider.providerId(),response.model(),target.kind().name(),fallback,"SUCCESS",attempt,promptFingerprint,null,attemptStartedAt,ms);
            meters.usageEvidence(response.inputTokens(),response.outputTokens());
            return Optional.of(new GatewayExecution(response,provider.providerId(),fallback,ms));
        }
        if(last!=null)throw last;
        return Optional.empty();
    }

    /** Compare effective configuration snapshots. This is not a DB lock, revision number or ABA-proof check. */
    private void requireSameConfiguration(String agent,Optional<Route> configured,Route route,Target target,
            AiModelProvider provider,RuntimeProfile runtime,CatalogModel model,AiExecutionAdmission admission) {
        admission.requireUnchanged();
        var currentRoute=catalog.route(agent);
        admission.requireUnchanged();
        if(!configured.equals(currentRoute)
                || (currentRoute.isEmpty() && registry.activeProvider().orElse(null)!=provider)
                || (currentRoute.isPresent() && !route.equals(currentRoute.get()))
                || registry.provider(target.provider()).orElse(null)!=provider
                || !Objects.equals(provider.modelId(),runtime.model())
                || !Objects.equals(provider.routingProfile().orElse(null),runtime))
            throw new IllegalStateException("AI_CONFIG_CHANGED");
        var currentModel=catalog.model(target,runtime.model());
        admission.requireUnchanged();
        if(!Objects.equals(currentModel.orElse(null),model)) throw new IllegalStateException("AI_CONFIG_CHANGED");
    }

    private static int effectiveContext(RuntimeProfile runtime,CatalogModel model) {
        return model.contextWindow()==null?runtime.contextWindow():Math.min(runtime.contextWindow(),model.contextWindow());
    }
    /** Read-only control-plane preview. No health probe, secret lookup, model call or usage write. */
    public RoutingPreview preview(String agent,long estimatedInputTokens) {
        var admission=AiExecutionAdmission.capture();
        var auth=SecurityContextHolder.getContext().getAuthentication();
        if(auth.getAuthorities().stream().noneMatch(a->"ROLE_ADMIN".equals(a.getAuthority())))
            throw new SecurityException("AI_ADMIN_REQUIRED");
        if(agent==null || !agent.matches("[A-Za-z0-9_-]{1,64}") || estimatedInputTokens<0 || estimatedInputTokens>MAX_INPUT_BYTES)
            throw new IllegalArgumentException("AI_INVALID_PREVIEW_REQUEST");
        if(!registry.isEnabled())return new RoutingPreview(false,false,false,List.of());
        boolean budgetBlocked=AiBudgetAdmission.hasUnimplementedLimits(jdbc);
        admission.requireUnchanged();
        var configured=catalog.route(agent);
        admission.requireUnchanged();
        var active=configured.isEmpty()?registry.activeProvider():Optional.<AiModelProvider>empty();
        admission.requireUnchanged();
        if(configured.isEmpty() && active.isEmpty())return new RoutingPreview(true,false,false,List.of());
        var route=configured.orElseGet(()->defaultRoute(active.orElseThrow().providerId()));
        List<PreviewTarget> result=new ArrayList<>();
        for(Target target:order(route,new UUID(0,0),false)) {
            admission.requireUnchanged();
            var provider=registry.provider(target.provider()).orElse(null);
            var runtime=provider==null?null:provider.routingProfile().orElse(null);
            admission.requireUnchanged();
            var model=runtime==null?null:catalog.model(target,runtime.model()).orElse(null);
            admission.requireUnchanged();
            var decision=provider==null || runtime==null || !Objects.equals(provider.modelId(),runtime.model())
                ? Decision.INVALID_PROFILE:evaluate(route,target,runtime,model,estimatedInputTokens,route.deadlineMs());
            result.add(new PreviewTarget(target.kind().name(),target.provider(),model==null?null:model.id(),decision==Decision.ELIGIBLE && budgetBlocked?"BUDGET_RESERVATION_REQUIRED":decision.name()));
        }
        admission.requireUnchanged();
        return new RoutingPreview(true,configured.isPresent(),route.enabled(),List.copyOf(result));
    }
    public record PreviewTarget(String routeKind,String provider,UUID catalogueModelId,String decision) {}
    public record RoutingPreview(boolean aiEnabled,boolean explicitRoute,boolean routeEnabled,List<PreviewTarget> targets) {}
    private long estimateInput(AiModelProvider.AiModelRequest request){
        try{
            long size=bytes(request.systemPrompt())+ (long) bytes(request.userMessage());
            long points=points(request.systemPrompt())+ (long) points(request.userMessage());
            if(size>MAX_INPUT_BYTES)throw new IllegalArgumentException("AI_INPUT_LIMIT");
            if(request.structuredContext()!=null && !request.structuredContext().isEmpty()) {
                byte[] encoded=json.writeValueAsBytes(request.structuredContext()); size+=encoded.length;
                if(size>MAX_INPUT_BYTES)throw new IllegalArgumentException("AI_INPUT_LIMIT");
                points+=points(new String(encoded,StandardCharsets.UTF_8));
            }
            return estimateTokens(size,points);
        }catch(RuntimeException ex){throw new IllegalArgumentException("AI_INPUT_INVALID_OR_TOO_LARGE");}
    }
    private static int bytes(String s){return s==null?0:s.getBytes(StandardCharsets.UTF_8).length;}
    private static int points(String s){return s==null?0:s.codePointCount(0,s.length());}
    private static long elapsed(long nanos){return Duration.ofNanos(System.nanoTime()-nanos).toMillis();}
    static boolean transientFailure(AiModelProvider provider,RuntimeException ex){
        if(ex instanceof ChatFailure f)return f.code()==ChatFailure.Code.TIMEOUT || f.code()==ChatFailure.Code.RATE_LIMIT;
        if(!"ollama".equalsIgnoreCase(provider.providerId()) || ex.getClass()!=IllegalStateException.class)return false;
        return Set.of("OLLAMA_TIMEOUT","OLLAMA_CONNECTION_FAILED","OLLAMA_HTTP_ERROR: status=429","OLLAMA_HTTP_ERROR: status=502",
                "OLLAMA_HTTP_ERROR: status=503","OLLAMA_HTTP_ERROR: status=504").contains(Objects.toString(ex.getMessage(),""));
    }
    private String promptFingerprint(AiModelProvider.AiModelRequest request){
        try{
            MessageDigest digest=MessageDigest.getInstance("SHA-256");
            digest.update(Objects.toString(request.systemPrompt(),"").getBytes(StandardCharsets.UTF_8));
            digest.update((byte)0);
            digest.update(Objects.toString(request.userMessage(),"").getBytes(StandardCharsets.UTF_8));
            digest.update((byte)0);
            if(request.structuredContext()!=null)digest.update(json.writeValueAsBytes(request.structuredContext()));
            return java.util.HexFormat.of().formatHex(digest.digest());
        }catch(Exception ex){
            try{return java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest((Objects.toString(request.systemPrompt(),"")+"|"+Objects.toString(request.userMessage(),"")).getBytes(StandardCharsets.UTF_8)));}
            catch(Exception fatal){throw new IllegalStateException("AI_PROMPT_FINGERPRINT_UNAVAILABLE",fatal);}
        }
    }

    private void recordInteraction(UUID correlation,UUID attempt,String agent,String provider,String model,String routeKind,
                                   boolean fallback,String outcome,UUID usageEventId,String fingerprint,String error,
                                   Instant startedAt,long latencyMs){
        AiInteractionRecorderPort recorder=interactionHistory;
        if(recorder==null)return;
        try{recorder.recordModelAttempt(new AiInteractionRecorderPort.ModelAttempt(
                correlation,attempt,agent,provider,model,routeKind,fallback,outcome,usageEventId,fingerprint,error,
                startedAt,Instant.now(),Math.max(0L,latencyMs)));}
        catch(RuntimeException ex){LOG.log(System.Logger.Level.WARNING,"AI interaction history failed (exception type only): {0}",ex.getClass().getSimpleName());}
    }

    private void failure(UUID correlation,UUID attempt,String agent,AiModelProvider provider,boolean fallback,long started,RuntimeException ex){
        jdbc.update("insert into ai_usage_event(id,agent_code,provider_code,model_code,success,fallback_used,latency_ms,input_tokens,output_tokens,error_code,observed_at,correlation_id) values(?,?,?,?,false,?,?,0,0,?,now(),?)",
                attempt,agent,provider.providerId(),provider.modelId(),fallback,elapsed(started),errorCode(ex),correlation.toString());
    }
    private void rejectedResponse(UUID correlation,UUID attempt,String agent,AiModelProvider provider,boolean fallback,long started,RuntimeException ex,AiModelProvider.AiModelResponse response){
        jdbc.update("insert into ai_usage_event(id,agent_code,provider_code,model_code,success,fallback_used,latency_ms,input_tokens,output_tokens,error_code,observed_at,correlation_id) values(?,?,?,?,false,?,?,?,?,?,now(),?)",
                attempt,agent,provider.providerId(),provider.modelId(),fallback,elapsed(started),response==null?0L:Math.max(0L,response.inputTokens()),
                response==null?0L:Math.max(0L,response.outputTokens()),errorCode(ex),correlation.toString());
    }
    private static String errorCode(RuntimeException ex){return ex instanceof ChatFailure f?f.code().name():ex.getClass().getSimpleName();}
    private void trace(UUID correlation,UUID attempt,Kind kind,boolean fallback,String outcome,long ms){
        meters.gatewayAttempt(kind.name(),fallback,outcome,ms);
        LOG.log(System.Logger.Level.INFO,"AI_ROUTE correlation={0} attempt={1} kind={2} fallback={3} outcome={4} latencyMs={5}",correlation,attempt,kind,fallback,outcome,ms);
    }
    public record GatewayExecution(AiModelProvider.AiModelResponse response,String provider,boolean fallbackUsed,long latencyMs){}
}
