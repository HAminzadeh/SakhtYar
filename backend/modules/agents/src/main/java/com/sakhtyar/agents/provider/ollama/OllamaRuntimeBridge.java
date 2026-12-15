package com.sakhtyar.agents.provider.ollama;

import com.sakhtyar.agents.provider.AiProperties;
import com.sakhtyar.airuntime.api.*;
import com.sakhtyar.airuntime.ollama.*;
import java.net.URI;
import java.time.Duration;
import java.util.Locale;
import java.util.concurrent.CancellationException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/** Server-side bridge; only one OllamaAiModelProvider bean and route ID.
 * Local daemon attestation is an operator assertion, not proof of firewall enforcement.
 */
@Component
public final class OllamaRuntimeBridge {
    private final AiProperties ai;
    private final OllamaProperties ollama;
    private final boolean legacy;
    private final boolean attested;
    private final LocalOllamaSettings settings;
    private final ChatPort port;
    public OllamaRuntimeBridge(AiProperties ai, OllamaProperties ollama, OllamaPerformanceTuner tuner,
            @Value("${app.ai.ollama.transport:legacy}") String transport,
            @Value("${app.ai.ollama.daemon-no-cloud-attested:false}") boolean attested) {
        this.ai=ai; this.ollama=ollama; this.attested=attested;
        String choice=transport.trim().toLowerCase(Locale.ROOT);
        if (!choice.equals("legacy") && !choice.equals("langchain4j")) throw new IllegalStateException("AI_OLLAMA_TRANSPORT_INVALID");
        legacy=choice.equals("legacy");
        if (legacy || !ai.isEnabled()) { settings=null; port=null; return; }
        if (!attested || !ollama.isNoCloud()) throw new IllegalStateException("AI_LOCAL_DAEMON_ATTESTATION_REQUIRED");
        settings=new LocalOllamaSettings(URI.create(ollama.getBaseUrl()),ollama.getModel(),ollama.getTemperature(),
                Math.max(512,ollama.getContextLength()),Math.max(32,ollama.getMaxPredictTokens()),Math.max(1,ollama.getNumBatch()),
                Math.max(1,tuner.numThreads()),ollama.isUseMmap(),parseKeepAlive(ollama.getKeepAlive()),ollama.isThink(),
                Duration.ofSeconds(Math.max(5,ollama.getTimeoutSeconds())));
        port=new LocalOllamaChatAdapter(settings,()->{com.sakhtyar.agents.provider.ModelInvocationPermit.requireClaimed();requireAdmission();});
    }
    public boolean legacyAllowed() { return legacy; }
    public boolean globalEnabled() { return ai.isEnabled() && !legacy && attested && ollama.isNoCloud(); }
    public void requireGlobalEnabled() { if (!globalEnabled()) throw new SecurityException("AI_DISABLED"); }
    void requireAdmission() {
        requireGlobalEnabled();
        if (Thread.currentThread().isInterrupted()) throw new CancellationException("AI_CANCELLED");
        var auth=SecurityContextHolder.getContext().getAuthentication();
        if (legacy || !attested || !ollama.isNoCloud() || settings==null || auth==null
                || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken
                || auth.getAuthorities()==null || auth.getAuthorities().stream().anyMatch(a->"ROLE_TESTER".equals(a.getAuthority())))
            throw new SecurityException("AI_LOCAL_ADMISSION_DENIED");
    }
    public boolean available() {
        if (port==null) return false;
        return LocalOllamaHealth.available(settings,this::requireAdmission);
    }
    public ChatResult chat(String system,String user) {
        com.sakhtyar.agents.provider.ModelInvocationPermit.beginTransport();
        requireAdmission();
        if (port==null) throw new SecurityException("AI_LOCAL_ADMISSION_DENIED");
        if (!LocalOllamaHealth.available(settings,this::requireAdmission))
            throw new ChatFailure(ChatFailure.Code.POLICY_DENIED);
        return port.chat(new ChatInput(system,user,ollama.isStructuredSchema()?ChatInput.OutputMode.PERSIAN_INTENT:ChatInput.OutputMode.JSON_OBJECT));
    }
    static int parseKeepAlive(String configured) {
        if (configured==null || configured.isBlank()) return -1;
        String s=configured.trim();
        try {
            if (s.matches("-1|[0-9]+")) return Integer.parseInt(s);
            if (s.matches("[0-9]+[smh]")) {
                int n=Integer.parseInt(s.substring(0,s.length()-1));
                return Math.multiplyExact(n,s.endsWith("h")?3600:s.endsWith("m")?60:1);
            }
        } catch (ArithmeticException | NumberFormatException ignored) { }
        throw new IllegalArgumentException("AI_OLLAMA_KEEP_ALIVE_UNSUPPORTED");
    }
}
