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
     * Backward-compatible accessor. The resolved selection is integrity checked.
     */
    public String systemPrompt() {
        return resolve().content();
    }

    /**
     * Resolves the exact prompt version used for an invocation.
     * Version zero denotes the reviewed classpath fallback, not a DB version.
     */
    public PromptSelection resolve() {
        return registry.findProduction(PROMPT_CODE)
                .map(version -> new PromptSelection(
                        version.systemPrompt(),
                        "DATABASE_PRODUCTION",
                        version.versionNo(),
                        version.contentSha256()
                ))
                .orElseGet(() -> new PromptSelection(
                        classpathFallback,
                        "CLASSPATH_FALLBACK",
                        0,
                        AiPromptRegistryService.contentHash(classpathFallback)
                ));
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

    public record PromptSelection(
            String content,
            String source,
            int versionNo,
            String contentSha256
    ) {
        public PromptSelection {
            Objects.requireNonNull(content, "content");
            Objects.requireNonNull(source, "source");
            AiPromptRegistryService.verifyContentHash(content, contentSha256);
        }
    }
}
