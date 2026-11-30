package com.sakhtyar.agents.provider;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

@Service
public class AiGateway {
    private final JdbcTemplate jdbc;
    private final AiModelRegistry registry;

    public AiGateway(JdbcTemplate jdbc, AiModelRegistry registry) {
        this.jdbc = jdbc;
        this.registry = registry;
    }

    public Optional<GatewayExecution> generate(String agent, AiModelProvider.AiModelRequest request) {
        requireRealAdmission();
        if (!registry.isEnabled()) return Optional.empty();
        if (agent == null || agent.isBlank() || request == null) {
            throw new IllegalArgumentException("AI_INVALID_REQUEST");
        }
        List<Target> targets = targets(agent);
        if (targets.isEmpty()) {
            var active = registry.activeProvider();
            if (active.isEmpty()) return Optional.empty();
            targets = List.of(new Target(active.get().providerId(), false));
        }
        RuntimeException last = null;
        boolean previousUnavailable = false;
        for (Target target : targets) {
            requireRealAdmission();
            if (!registry.isEnabled()) return Optional.empty();
            var candidate = registry.provider(target.code());
            if (candidate.isEmpty()) {
                previousUnavailable = true;
                continue;
            }
            AiModelProvider provider = candidate.get();
            boolean fallback = previousUnavailable || target.fallback();
            Instant started = Instant.now();
            AiModelProvider.AiModelResponse response;
            try {
                if (!provider.available()) {
                    previousUnavailable = true;
                    continue;
                }
                requireRealAdmission();
                if (!registry.isEnabled()) return Optional.empty();
                response = provider.generate(request);
                if (response == null) throw new IllegalStateException("AI_EMPTY_RESPONSE");
            } catch (RuntimeException ex) {
                // Audit failure must propagate, never trigger another model call.
                failure(agent, provider, fallback, started, ex);
                // Until all providers expose typed errors, only explicitly recognized
                // legacy transport errors may trigger fallback. Unknown errors fail closed.
                if (!isLegacyTransient(provider, ex) || Thread.currentThread().isInterrupted()) throw ex;
                last = ex;
                previousUnavailable = true;
                continue;
            }
            // Keep persistence outside the fallback catch: a successful call cannot
            // be repeated just because the usage insert fails.
            return Optional.of(recordSuccess(agent, provider, fallback, started, response));
        }
        if (last != null) throw last;
        return Optional.empty();
    }

    private static void requireRealAdmission() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getAuthorities() != null && auth.getAuthorities().stream()
                .anyMatch(a -> "ROLE_TESTER".equals(a.getAuthority()))) {
            throw new SecurityException("TESTER cannot invoke REAL AI providers");
        }
        if (Thread.currentThread().isInterrupted()) {
            throw new CancellationException("AI_CANCELLED");
        }
    }

    private static boolean isLegacyTransient(AiModelProvider provider, RuntimeException ex) {
        if (!"ollama".equalsIgnoreCase(provider.providerId()) || ex.getClass() != IllegalStateException.class) {
            return false;
        }
        String code = ex.getMessage();
        return "OLLAMA_TIMEOUT".equals(code) || "OLLAMA_CONNECTION_FAILED".equals(code)
                || "OLLAMA_HTTP_ERROR: status=429".equals(code)
                || "OLLAMA_HTTP_ERROR: status=502".equals(code)
                || "OLLAMA_HTTP_ERROR: status=503".equals(code)
                || "OLLAMA_HTTP_ERROR: status=504".equals(code);
    }

    private List<Target> targets(String agent) {
        var rows = jdbc.queryForList("select pp.code primary_provider,fp.code fallback_provider,cp.code canary_provider,r.canary_weight_percent from ai_agent_route r left join ai_provider pp on pp.id=r.primary_provider_id left join ai_provider fp on fp.id=r.fallback_provider_id left join ai_provider cp on cp.id=r.canary_provider_id where upper(r.agent_code)=upper(?) and r.enabled=true", agent);
        if (rows.isEmpty()) return List.of();
        var row = rows.getFirst();
        String primary = (String) row.get("primary_provider");
        String fallback = (String) row.get("fallback_provider");
        String canary = (String) row.get("canary_provider");
        int weight = row.get("canary_weight_percent") == null ? 0 : ((Number) row.get("canary_weight_percent")).intValue();
        ArrayList<Target> result = new ArrayList<>();
        // Preserve existing canary flag semantics pending AI-02 route migration.
        if (canary != null && weight > 0 && ThreadLocalRandom.current().nextInt(100) < weight) addTarget(result, canary, true);
        if (primary != null) addTarget(result, primary, false);
        if (fallback != null) addTarget(result, fallback, true);
        return result;
    }

    private static void addTarget(List<Target> targets, String code, boolean fallback) {
        if (targets.stream().noneMatch(t -> t.code().trim().equalsIgnoreCase(code.trim()))) {
            targets.add(new Target(code, fallback));
        }
    }

    private GatewayExecution recordSuccess(String agent, AiModelProvider provider, boolean fallback,
                                           Instant started, AiModelProvider.AiModelResponse response) {
        long elapsed = Duration.between(started, Instant.now()).toMillis();
        jdbc.update("insert into ai_usage_event(id,agent_code,provider_code,model_code,success,fallback_used,latency_ms,input_tokens,output_tokens,observed_at) values(?,?,?,?,true,?,?,?,?,now())",
                UUID.randomUUID(), agent, provider.providerId(), response.model(), fallback, elapsed, response.inputTokens(), response.outputTokens());
        return new GatewayExecution(response, provider.providerId(), fallback, elapsed);
    }

    private void failure(String agent, AiModelProvider provider, boolean fallback, Instant started, RuntimeException ex) {
        jdbc.update("insert into ai_usage_event(id,agent_code,provider_code,model_code,success,fallback_used,latency_ms,input_tokens,output_tokens,error_code,observed_at) values(?,?,?,?,false,?,?,0,0,?,now())",
                UUID.randomUUID(), agent, provider.providerId(), provider.modelId(), fallback,
                Duration.between(started, Instant.now()).toMillis(), ex.getClass().getSimpleName());
    }

    private record Target(String code, boolean fallback) {}

    public record GatewayExecution(AiModelProvider.AiModelResponse response, String provider, boolean fallbackUsed, long latencyMs) {}
}
