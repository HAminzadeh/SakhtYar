package com.sakhtyar.airuntime.external;

import com.sakhtyar.airuntime.api.ChatFailure;
import java.net.URI;
import java.time.Duration;
import java.util.Objects;

/** Server configuration, not a user-facing request DTO. No secret values are stored here. */
public record ExternalModelSettings(Provider provider, URI baseUri, String model,
        int maxOutputTokens, Duration timeout, boolean enabled) {
    public enum Provider {
        OPENAI("SAKHTYAR_AI_OPENAI_API_KEY"), ANTHROPIC("SAKHTYAR_AI_ANTHROPIC_API_KEY"),
        GEMINI("SAKHTYAR_AI_GEMINI_API_KEY"), AZURE_OPENAI("SAKHTYAR_AI_AZURE_OPENAI_API_KEY"),
        MISTRAL("SAKHTYAR_AI_MISTRAL_API_KEY"), DEEPSEEK("SAKHTYAR_AI_DEEPSEEK_API_KEY"), VLLM("SAKHTYAR_AI_VLLM_API_KEY");
        private final String secretEnv;
        Provider(String secretEnv) { this.secretEnv=secretEnv; }
        public String secretEnv() { return secretEnv; }
    }
    public ExternalModelSettings {
        Objects.requireNonNull(provider); Objects.requireNonNull(baseUri); Objects.requireNonNull(timeout);
        if (baseUri.getHost()==null || baseUri.getUserInfo()!=null || baseUri.getRawQuery()!=null
                || baseUri.getFragment()!=null || !baseUri.normalize().equals(baseUri)
                || model==null || !model.matches("[A-Za-z0-9][A-Za-z0-9_.:/-]{0,127}") || model.contains("..")
                || maxOutputTokens<1 || maxOutputTokens>32768 || timeout.compareTo(Duration.ofMillis(1))<0
                || timeout.compareTo(Duration.ofMinutes(5))>0 || !validEndpoint(provider,baseUri))
            throw new ChatFailure(ChatFailure.Code.INVALID_REQUEST);
    }
    private static boolean validEndpoint(Provider provider, URI u) {
        String h=u.getHost(), p=u.getRawPath();
        if (provider==Provider.VLLM) return "http".equals(u.getScheme()) && "127.0.0.1".equals(h)
                && u.getPort()>0 && u.getPort()<=65535 && "/v1".equals(p);
        if (!"https".equals(u.getScheme()) || u.getPort()!=-1) return false;
        return switch(provider) {
            case OPENAI -> h.equals("api.openai.com") && p.equals("/v1");
            case ANTHROPIC -> h.equals("api.anthropic.com") && p.equals("/v1");
            case GEMINI -> h.equals("generativelanguage.googleapis.com") && p.equals("/v1beta/openai");
            case AZURE_OPENAI -> h.matches("[a-z0-9][a-z0-9-]{0,62}\\.openai\\.azure\\.com") && p.equals("/openai/v1");
            case MISTRAL -> h.equals("api.mistral.ai") && p.equals("/v1");
            case DEEPSEEK -> h.equals("api.deepseek.com") && p.isEmpty();
            case VLLM -> false;
        };
    }
    public URI chatUri() { return URI.create(baseUri.toString()+(provider==Provider.ANTHROPIC?"/messages":"/chat/completions")); }
    @Override public String toString() { return "ExternalModelSettings[provider="+provider+", enabled="+enabled+", redacted]"; }
}
