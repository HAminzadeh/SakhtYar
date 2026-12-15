package com.sakhtyar.bootstrap;

import com.sakhtyar.agents.security.AgentDataAdmission;
import com.sakhtyar.airuntime.api.RuntimeSafety;
import com.sakhtyar.intelligence.domain.IntelligenceComponent;
import com.sakhtyar.market.application.MarketIntelligenceService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Map;
import java.util.Set;

/**
 * No market ingest, publication, prices, outbox, provider or free-text execution.
 */
@Component
public class Ai14MarketFreshnessComponent implements IntelligenceComponent {
    private final MarketIntelligenceService market;
    private final AgentDataAdmission admission;
    private final JdbcTemplate jdbc;
    private final boolean enabled;

    public Ai14MarketFreshnessComponent(MarketIntelligenceService market, AgentDataAdmission admission, JdbcTemplate jdbc,
                                        @Value("${sakhtyar.ai.automation.enabled:false}") boolean enabled) {
        this.market = market;
        this.admission = admission;
        this.jdbc = jdbc;
        this.enabled = enabled;
    }

    @Override
    public ComponentDescriptor descriptor() {
        return new ComponentDescriptor("ai14-market-freshness", "1", "MARKET_SCOPE_V1", "MARKET_FRESHNESS_V1", false);
    }

    @Override
    public Set<String> requiredAuthorities() {
        return Set.of("AGENT_USE", "CASE_READ");
    }

    private void check() {
        if (!enabled || RuntimeSafety.stopped() || Thread.currentThread().isInterrupted())
            throw new java.util.concurrent.CancellationException("AUTOMATION_DISABLED_OR_STOPPED");
        admission.requireActor();
        var a = SecurityContextHolder.getContext().getAuthentication();
        if (a.getAuthorities().stream().noneMatch(g -> "AGENT_USE".equals(g.getAuthority())) || a.getAuthorities().stream().noneMatch(g -> "CASE_READ".equals(g.getAuthority())))
            throw new SecurityException("AUTOMATION_ACCESS_DENIED");
        if (!"REAL".equals(jdbc.queryForObject("select coalesce(nullif(current_setting('app.sakhtyar_scope',true),''),'REAL')", String.class)))
            throw new SecurityException("AUTOMATION_SCOPE_DENIED");
    }

    @Override
    public ComponentResult execute(ComponentContext ctx) {
        check();
        var t = Ai14AutomationPolicy.marketArtifact(ctx.inputArtifactId());
        var s = market.summary(t.city(), null, null, null, t.periodDays());
        check();
        var state = Ai14AutomationPolicy.freshness(s.sampleCount(), s.latestObservedAt(), Instant.now());
        return switch (state) {
            case FRESH -> new ComponentResult("MARKET_FRESH", Map.of("freshness", "FRESH"), Outcome.COMPLETED);
            case STALE -> new ComponentResult(null, Map.of("freshness", "STALE"), Outcome.PARTIAL);
            case NO_DATA -> new ComponentResult(null, Map.of("freshness", "NO_DATA"), Outcome.NEEDS_INPUT);
            case INVALID -> new ComponentResult(null, Map.of("freshness", "INVALID"), Outcome.FAILED);
        };
    }
}
