package com.sakhtyar.airuntime.api;

import java.util.List;

/** Embeddings preserve input order; no provider types in this contract. Implementation belongs to AI-06. */
public interface EmbeddingPort {
    List<List<Float>> embed(List<String> texts);
}
