package com.sakhtyar.agents.provider;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

@Service
public class PersianAgentPromptService {

    private static final String PROMPT_PATH = "prompts/persian-agent-system.txt";
    private static final String PROMPT_CODE = "persian-agent-system";

    private final AiPromptRegistryService registry;
    private final String classpathFallback;

    public PersianAgentPromptService(AiPromptRegistryService registry) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.classpathFallback = loadPrompt();
    }

    /**
     * Uses the latest integrity-verified PRODUCTION version when one exists.
     * The reviewed classpath prompt remains the deterministic configuration
     * fallback until an administrator explicitly publishes a database version.
     */
    public String systemPrompt() {
        return registry.findProduction(PROMPT_CODE)
                .map(AiPromptRegistryService.PromptVersion::systemPrompt)
                .orElse(classpathFallback);
    }

    private String loadPrompt() {
        ClassPathResource resource = new ClassPathResource(PROMPT_PATH);
        try (InputStream input = resource.getInputStream()) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new IllegalStateException(
                    "Could not load Persian Agent prompt: " + PROMPT_PATH,
                    ex
            );
        }
    }
}
