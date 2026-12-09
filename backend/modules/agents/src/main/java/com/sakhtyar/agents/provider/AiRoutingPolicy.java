package com.sakhtyar.agents.provider;

import java.net.URI;
import java.math.BigDecimal;
import java.util.*;

/** Pure, provider-neutral selection rules. No IO, payload logging or caller-supplied authorization. */
public final class AiRoutingPolicy {
    private AiRoutingPolicy() {}
    public static final long DEFAULT_DEADLINE_MS = 180_000;
    public static final long MAX_DEADLINE_MS = 300_000;
    public static final int MAX_INPUT_BYTES = 2 * 1024 * 1024;
    public enum Kind { DEFAULT, PRIMARY, CANARY, FALLBACK }
    public enum Decision { ELIGIBLE, INVALID_PROFILE, NOT_LOCAL, MODEL_MISMATCH, DISABLED,
        CAPABILITY_MISMATCH, CONTEXT_LIMIT, OUTPUT_LIMIT, COST_UNKNOWN, ENDPOINT_MISMATCH, DEADLINE }
    public record RuntimeProfile(String model, URI endpoint, int contextWindow, int maxOutputTokens,
                                 long attemptTimeoutMs, boolean json, boolean tools, boolean vision) {
        public RuntimeProfile {
            if (model == null || model.isBlank() || model.length() > 128 || endpoint == null
                    || contextWindow < 1 || maxOutputTokens < 1 || maxOutputTokens >= contextWindow
                    || attemptTimeoutMs < 1 || attemptTimeoutMs > MAX_DEADLINE_MS)
                throw new IllegalArgumentException("AI_INVALID_RUNTIME_PROFILE");
        }
    }
    public record Target(String provider, UUID modelId, Kind kind) {
        public Target { if (provider == null || provider.isBlank() || kind == null) throw new IllegalArgumentException("AI_INVALID_TARGET"); }
    }
    public record Route(boolean enabled, String strategy, Target primary, Target fallback, Target canary,
                        int canaryWeight, long deadlineMs, boolean requireJson, boolean requireTools,
                        boolean requireVision, boolean localOnly, BigDecimal costCap,
                        UUID routeId, long revision) {
        // Default in-memory routes and pure policy callers have no persisted stamp.
        public Route(boolean enabled, String strategy, Target primary, Target fallback, Target canary,
                     int canaryWeight, long deadlineMs, boolean requireJson, boolean requireTools,
                     boolean requireVision, boolean localOnly, BigDecimal costCap) {
            this(enabled,strategy,primary,fallback,canary,canaryWeight,deadlineMs,requireJson,
                    requireTools,requireVision,localOnly,costCap,null,0);
        }
        public Route {
            if ((routeId == null && revision != 0) || (routeId != null && revision < 1))
                throw new IllegalArgumentException("AI_INVALID_ROUTE_REVISION");
            if (strategy == null || canaryWeight < 0 || canaryWeight > 100 || deadlineMs < 1
                    || deadlineMs > MAX_DEADLINE_MS || (costCap != null && costCap.signum() < 0))
                throw new IllegalArgumentException("AI_INVALID_ROUTE_CONFIG");
        }
    }
    public record CatalogModel(UUID id, String model, boolean providerEnabled, boolean modelEnabled,
                               String lifecycle, String environment, String endpoint,
                               Integer contextWindow, Integer maxOutputTokens,
                               boolean json, boolean tools, boolean vision) {}
    public static Route defaultRoute(String provider) {
        return new Route(true, "PRIMARY_FALLBACK", new Target(provider, null, Kind.DEFAULT), null, null,
                0, DEFAULT_DEADLINE_MS, false, false, false, true, null);
    }
    /** The seed is a server-generated correlation ID, never prompt text or an external caller override. */
    public static List<Target> order(Route route, UUID seed, boolean qualityApproved) {
        Objects.requireNonNull(route); Objects.requireNonNull(seed);
        if (!route.enabled() || !("PRIMARY_FALLBACK".equals(route.strategy()) || "CANARY".equals(route.strategy()))) return List.of();
        // This release has no verified rollout approval store. Gateway passes false.
        List<Target> out = new ArrayList<>();
        if (qualityApproved && route.canaryWeight() > Math.floorMod(seed.hashCode(), 100)) add(out, route.canary());
        add(out, route.primary()); add(out, route.fallback());
        return List.copyOf(out);
    }
    private static void add(List<Target> out, Target t) {
        if (t != null && out.stream().noneMatch(x -> x.provider().trim().equalsIgnoreCase(t.provider().trim())
                && Objects.equals(x.modelId(), t.modelId()))) out.add(t);
    }
    public static boolean loopback(URI uri) {
        return uri != null && "http".equals(uri.getScheme()) && "127.0.0.1".equals(uri.getHost())
                && uri.getPort() > 0 && uri.getPort() <= 65535 && uri.getUserInfo() == null
                && uri.getQuery() == null && uri.getFragment() == null
                && ("".equals(uri.getRawPath()) || "/".equals(uri.getRawPath()));
    }
    private static boolean sameEndpoint(String configured, URI runtime) {
        if (configured == null || configured.isBlank()) return true; // runtime is authoritative
        try { URI u = URI.create(configured.trim()); return loopback(u) && u.getPort() == runtime.getPort(); }
        catch (IllegalArgumentException ex) { return false; }
    }
    public static Decision evaluate(Route route, Target target, RuntimeProfile runtime, CatalogModel model,
                                    long inputEstimate, long remainingMs) {
        if (runtime == null || model == null) return Decision.INVALID_PROFILE;
        if (!loopback(runtime.endpoint()) || !"LOCAL".equalsIgnoreCase(model.environment())
                || runtime.model().toLowerCase(Locale.ROOT).contains("cloud")) return Decision.NOT_LOCAL;
        if (!sameEndpoint(model.endpoint(), runtime.endpoint())) return Decision.ENDPOINT_MISMATCH;
        if (!model.providerEnabled() || !model.modelEnabled() || !"ACTIVE".equalsIgnoreCase(model.lifecycle())) return Decision.DISABLED;
        if (model.id() == null || (target.modelId() != null && !target.modelId().equals(model.id()))
                || !runtime.model().equals(model.model())) return Decision.MODEL_MISMATCH;
        if ((route.requireJson() && !(model.json() && runtime.json())) || (route.requireTools() && !(model.tools() && runtime.tools()))
                || (route.requireVision() && !(model.vision() && runtime.vision()))) return Decision.CAPABILITY_MISMATCH;
        // Currency and versioned pricing are not yet authoritative. Never claim a zero cost.
        if (route.costCap() != null) return Decision.COST_UNKNOWN;
        int context = model.contextWindow() == null ? runtime.contextWindow() : Math.min(runtime.contextWindow(), model.contextWindow());
        if (model.maxOutputTokens() != null && model.maxOutputTokens() < runtime.maxOutputTokens()) return Decision.OUTPUT_LIMIT;
        // Input tokens are an explicit heuristic; actual token usage is validated after invocation.
        if (inputEstimate < 0 || inputEstimate > MAX_INPUT_BYTES || inputEstimate + runtime.maxOutputTokens() > context) return Decision.CONTEXT_LIMIT;
        if (remainingMs <= 0 || runtime.attemptTimeoutMs() > route.deadlineMs()) return Decision.DEADLINE;
        return Decision.ELIGIBLE;
    }
    /** Conservative heuristic, NOT a tokenizer or a guaranteed token upper bound. */
    public static long estimateTokens(long utf8Bytes, long codePoints) {
        if (utf8Bytes < 0 || utf8Bytes > MAX_INPUT_BYTES || codePoints < 0 || codePoints > utf8Bytes)
            throw new IllegalArgumentException("AI_INPUT_LIMIT");
        return 128L + Math.max((utf8Bytes+2)/3, (codePoints+1)/2);
    }
    public static boolean responseModelMatches(String configured, String returned) {
        return configured != null && (configured.equals(returned) || (!configured.contains(":") && (configured+":latest").equals(returned)));
    }
}
