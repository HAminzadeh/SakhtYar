package com.sakhtyar.airuntime.ollama;

import com.sakhtyar.airuntime.api.ChatAdmission;
import com.sakhtyar.airuntime.transport.PinnedHttpTransport;
import java.net.URI;
import java.time.Duration;
import java.util.Map;
import tools.jackson.databind.ObjectMapper;

/** No model inference; use only with the same admission as chat. */
public final class LocalOllamaHealth {
    private LocalOllamaHealth() { }
    public static boolean available(LocalOllamaSettings settings, ChatAdmission admission) {
        try {
            com.sakhtyar.airuntime.api.RuntimeSafety.requireRunning();
            URI uri = URI.create(settings.baseUrl()+"/api/tags");
            Duration timeout = settings.timeout().compareTo(Duration.ofSeconds(5))>0 ? Duration.ofSeconds(5) : settings.timeout();
            var result = new PinnedHttpTransport(uri,timeout).exchange(uri,"GET",Map.of(),null,()->{com.sakhtyar.airuntime.api.RuntimeSafety.requireRunning();admission.requireAllowed();});
            if (result.status()!=200) return false;
            var models = new ObjectMapper().readTree(result.body()).path("models");
            if (!models.isArray()) return false;
            for (var item : models) {
                if (matches(settings.model(),item.path("name").asText("")) || matches(settings.model(),item.path("model").asText(""))) {
                    // Fail closed on explicit remote metadata. Absence does not prove no-cloud.
                    if ((item.has("remote_host") && !item.path("remote_host").isNull()) || (item.has("remote_model") && !item.path("remote_model").isNull())) return false;
                    return true;
                }
            }
            return false;
        } catch (RuntimeException ex) { return false; }
    }
    private static boolean matches(String configured,String candidate) {
        return configured.equals(candidate) || (!configured.contains(":") && (configured+":latest").equals(candidate));
    }
}
