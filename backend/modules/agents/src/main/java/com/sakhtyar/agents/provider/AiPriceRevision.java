package com.sakhtyar.agents.provider;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Immutable approved price snapshot. No implicit FX, no pricing from model output. */
public record AiPriceRevision(UUID id, UUID modelId, long revision, Currency currency,
                              BigDecimal inputPerMillion, BigDecimal outputPerMillion,
                              Instant effectiveFrom, String sourceRef) {
    public enum Currency { USD, EUR, IRR }
    public static final long MAX_TOKENS = 2_097_152L;
    public AiPriceRevision {
        Objects.requireNonNull(id); Objects.requireNonNull(modelId);
        Objects.requireNonNull(currency); Objects.requireNonNull(effectiveFrom);
        if (revision < 1 || sourceRef == null || sourceRef.isBlank() || sourceRef.length() > 500)
            throw new IllegalArgumentException("AI_PRICE_PROVENANCE_REQUIRED");
        inputPerMillion = rate(inputPerMillion);
        outputPerMillion = rate(outputPerMillion);
    }
    private static BigDecimal rate(BigDecimal value) {
        if (value == null || value.signum() < 0 || value.compareTo(new BigDecimal("999999999999.999999")) > 0)
            throw new IllegalArgumentException("AI_PRICE_RATE_INVALID");
        return value.setScale(6, RoundingMode.UNNECESSARY);
    }
    public BigDecimal quote(long inputTokens, long outputTokens) {
        if (inputTokens < 0 || outputTokens < 0 || inputTokens > MAX_TOKENS || outputTokens > MAX_TOKENS)
            throw new IllegalArgumentException("AI_PRICE_TOKEN_COUNT_INVALID");
        return inputPerMillion.multiply(BigDecimal.valueOf(inputTokens))
                .add(outputPerMillion.multiply(BigDecimal.valueOf(outputTokens)))
                .movePointLeft(6).setScale(8, RoundingMode.CEILING);
    }
    /** Currency must be explicit, including an explicit zero price. */
    public boolean fits(BigDecimal cap, Currency capCurrency, long inputTokens, long outputTokens) {
        if (cap == null || cap.signum() < 0 || capCurrency != currency)
            throw new IllegalArgumentException("AI_PRICE_CAP_INVALID_OR_CURRENCY_MISMATCH");
        return quote(inputTokens, outputTokens).compareTo(cap) <= 0;
    }
}
