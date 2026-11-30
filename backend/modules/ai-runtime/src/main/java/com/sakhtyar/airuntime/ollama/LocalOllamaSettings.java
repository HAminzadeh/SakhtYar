package com.sakhtyar.airuntime.ollama;

import java.net.URI;
import java.time.Duration;

/** Isolated adapter configuration. This does not attest the daemon's own no-cloud setting. */
public record LocalOllamaSettings(URI endpoint, String model, double temperature,
                                  int contextLength, int maxOutputTokens, int numBatch,
                                  int numThreads, boolean useMmap, int keepAliveSeconds,
                                  boolean think, Duration timeout) {
    public LocalOllamaSettings {
        if (endpoint == null || !"http".equals(endpoint.getScheme())
                || !"127.0.0.1".equals(endpoint.getHost())
                || endpoint.getPort() < 1 || endpoint.getPort() > 65535
                || endpoint.getUserInfo() != null || endpoint.getQuery() != null
                || endpoint.getFragment() != null
                || !("".equals(endpoint.getRawPath()) || "/".equals(endpoint.getRawPath()))) {
            throw new IllegalArgumentException("OLLAMA_LOCAL_ENDPOINT_REQUIRED");
        }
        if (model == null || !model.matches("[A-Za-z0-9][A-Za-z0-9_.:/-]{0,127}")
                || model.toLowerCase(java.util.Locale.ROOT).contains("cloud")
                || model.contains("..") || !Double.isFinite(temperature)
                || temperature < 0 || temperature > 2 || contextLength < 512
                || maxOutputTokens < 1 || maxOutputTokens > contextLength || numBatch < 1
                || numThreads < 1 || keepAliveSeconds < -1 || timeout == null
                || timeout.isNegative() || timeout.isZero() || timeout.compareTo(Duration.ofMinutes(5)) > 0) {
            throw new IllegalArgumentException("OLLAMA_INVALID_SETTINGS");
        }
    }
    public String baseUrl() { return "http://127.0.0.1:" + endpoint.getPort(); }
}
