package com.sakhtyar.airuntime.api;

import java.util.List;

/** Results reference zero-based input positions; authorization and score semantics belong to AI-06. */
public interface RerankingPort {
    List<Score> rank(String query, List<String> candidates);
    record Score(int index, double value) {
        public Score { if (index<0 || !Double.isFinite(value)) throw new IllegalArgumentException("INVALID_RERANK_SCORE"); }
    }
}
