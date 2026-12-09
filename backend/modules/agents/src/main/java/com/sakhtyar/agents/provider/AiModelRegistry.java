package com.sakhtyar.agents.provider;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.Optional;
import org.springframework.stereotype.Service;

/**
 * Resolves the configured model provider while keeping agents independent from
 * Ollama/OpenAI/Gemini-specific implementations.
 */
@Service
public class AiModelRegistry {

    private final AiProperties properties;
    private final Map<String, AiModelProvider> providers;

    public AiModelRegistry(
            AiProperties properties,
            List<AiModelProvider> providerList
    ) {
        this.properties = properties;
        LinkedHashMap<String, AiModelProvider> values = new LinkedHashMap<>();
        for (AiModelProvider provider : providerList) {
            String id = provider.providerId();
            if (id == null || id.isBlank()) {
                throw new IllegalStateException("AI_PROVIDER_ID_REQUIRED");
            }
            if (values.putIfAbsent(normalizeId(id), provider) != null) {
                throw new IllegalStateException("AI_DUPLICATE_PROVIDER_ID");
            }
        }
        this.providers = Map.copyOf(values);
    }

    public boolean isEnabled() {
        return properties.isEnabled();
    }

    private static String normalizeId(String id) {
        return id.trim().toLowerCase(Locale.ROOT);
    }

    public Optional<AiModelProvider> provider(String id) {
        if (!isEnabled() || id == null || id.isBlank()) return Optional.empty();
        return Optional.ofNullable(providers.get(normalizeId(id)));
    }

    public List<String> registeredProviderIds() { return providers.keySet().stream().sorted().toList(); }

    public Optional<AiModelProvider> activeProvider() {
        if (!properties.isEnabled()) {
            return Optional.empty();
        }
        String id = properties.getProvider() == null
                ? ""
                : normalizeId(properties.getProvider());
        return Optional.ofNullable(providers.get(id));
    }

    /** Local diagnostic only; not a model execution authorization or case ACL. */
    public boolean probeLocal(String id) {
        try {
            var admission=AiExecutionAdmission.capture();
            var p=provider(id).orElse(null);
            if(p==null) return false;
            var profile=p.routingProfile().orElse(null);
            if(profile==null || !AiRoutingPolicy.loopback(profile.endpoint())
                    || !profile.model().equals(p.modelId())
                    || profile.model().toLowerCase(Locale.ROOT).contains("cloud")) return false;
            admission.requireUnchanged();
            if(!isEnabled()) return false;
            boolean available=p.available();
            admission.requireUnchanged();
            return isEnabled() && available;
        } catch(RuntimeException denied) { return false; }
    }

    public void requireManagementProbeAdmission() {
        AiExecutionAdmission.capture();
        var auth=org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        if(auth.getAuthorities().stream().noneMatch(a->"AI_MANAGE".equals(a.getAuthority()) || "ROLE_ADMIN".equals(a.getAuthority())))
            throw new SecurityException("AI_MANAGEMENT_REQUIRED");
    }

    public AiRuntimeStatus status() {
        if (!properties.isEnabled()) {
            return new AiRuntimeStatus(false, properties.getProvider(), null, false,
                    "\u0647\u0648\u0634 \u0645\u0635\u0646\u0648\u0639\u06CC \u0645\u062D\u0644\u06CC \u062F\u0631 \u062A\u0646\u0638\u06CC\u0645\u0627\u062A \u063A\u06CC\u0631\u0641\u0639\u0627\u0644 \u0627\u0633\u062A.");
        }

        Optional<AiModelProvider> active = activeProvider();
        if (active.isEmpty()) {
            return new AiRuntimeStatus(true, properties.getProvider(), null, false,
                    "Provider \u062A\u0646\u0638\u06CC\u0645\u200C\u0634\u062F\u0647 \u062F\u0631 Backend \u062B\u0628\u062A \u0646\u0634\u062F\u0647 \u0627\u0633\u062A.");
        }

        AiModelProvider provider = active.get();
        boolean available;
        String message;
        try {
            available = probeLocal(provider.providerId());
            message = available
                    ? "Provider \u0645\u062D\u0644\u06CC \u0648 \u0645\u062F\u0644 \u062A\u0646\u0638\u06CC\u0645\u200C\u0634\u062F\u0647 \u062F\u0631 \u062F\u0633\u062A\u0631\u0633 \u0647\u0633\u062A\u0646\u062F."
                    : "Provider \u062F\u0631 \u062F\u0633\u062A\u0631\u0633 \u0646\u06CC\u0633\u062A \u06CC\u0627 \u0645\u062F\u0644 \u0647\u0646\u0648\u0632 \u062F\u0627\u0646\u0644\u0648\u062F \u0646\u0634\u062F\u0647 \u0627\u0633\u062A.";
        } catch (RuntimeException ex) {
            available = false;
            message = "\u0627\u062A\u0635\u0627\u0644 \u0628\u0647 Provider \u0645\u062D\u0644\u06CC \u0646\u0627\u0645\u0648\u0641\u0642 \u0628\u0648\u062F: " + safeMessage(ex);
        }

        return new AiRuntimeStatus(
                true,
                provider.providerId(),
                provider.modelId(),
                available,
                message
        );
    }

    private String safeMessage(RuntimeException ex) {
        return ex.getClass().getSimpleName();
    }

    public record AiRuntimeStatus(
            boolean enabled,
            String provider,
            String model,
            boolean available,
            String message
    ) {
    }
}
