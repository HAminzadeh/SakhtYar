package com.sakhtyar.agents.provider;

import org.springframework.jdbc.core.JdbcTemplate;

/** Interim fail-closed guard: configured limits must not be silently ignored.
 * Until scope/currency, reservation and reconciliation are implemented, any active
 * non-null limit blocks generation. Does not reserve money or count tokens.
 */
final class AiBudgetAdmission {
    private AiBudgetAdmission() {}
    static boolean hasUnimplementedLimits(JdbcTemplate jdbc) {
        var rows=jdbc.queryForList("""
                select id from ai_budget_policy where enabled=true and
                (monthly_budget is not null or requests_per_minute is not null or tokens_per_minute is not null)
                limit 1
                """);
        if(rows==null) throw new IllegalStateException("AI_BUDGET_POLICY_UNAVAILABLE");
        return !rows.isEmpty();
    }
    static void requireNoUnimplementedLimits(JdbcTemplate jdbc) {
        if(hasUnimplementedLimits(jdbc)) throw new IllegalStateException("AI_BUDGET_RESERVATION_REQUIRED");
    }
}
