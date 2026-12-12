package com.sakhtyar.agents.provider;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

class AiPromptRegistryServiceTest {

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void contentHashUsesUtf8Sha256() {
        assertEquals(
                "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824",
                AiPromptRegistryService.contentHash("hello")
        );
    }

    @Test
    void storedHashMustMatchExactPromptContent() {
        String hash = AiPromptRegistryService.contentHash("پرامپت آزمایشی");
        AiPromptRegistryService.verifyContentHash("پرامپت آزمایشی", hash);
        assertThrows(
                IllegalStateException.class,
                () -> AiPromptRegistryService.verifyContentHash("پرامپت تغییرکرده", hash)
        );
        assertThrows(
                IllegalStateException.class,
                () -> AiPromptRegistryService.verifyContentHash("پرامپت آزمایشی", null)
        );
    }

    @Test
    void promptMutationRequiresAiManageBeforeDatabaseAccess() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        AiPromptRegistryService service = new AiPromptRegistryService(jdbc);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(
                        "ordinary-user",
                        "not-a-secret",
                        List.of(new SimpleGrantedAuthority("ROLE_USER"))
                )
        );

        assertThrows(
                AccessDeniedException.class,
                () -> service.createDraft(new AiPromptRegistryService.PromptDraft(
                        "persian-agent-system",
                        "PERSIAN",
                        "Persian Agent System",
                        null,
                        "Synthetic prompt",
                        "test"
                ))
        );
        verifyNoInteractions(jdbc);
    }

    @Test
    void testerCannotManagePromptsEvenIfAiManageAuthorityIsPresent() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        AiPromptRegistryService service = new AiPromptRegistryService(jdbc);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(
                        "tester",
                        "not-a-secret",
                        List.of(
                                new SimpleGrantedAuthority("AI_MANAGE"),
                                new SimpleGrantedAuthority("ROLE_TESTER")
                        )
                )
        );

        assertThrows(
                AccessDeniedException.class,
                () -> service.createDraft(new AiPromptRegistryService.PromptDraft(
                        "persian-agent-system",
                        "PERSIAN",
                        "Persian Agent System",
                        null,
                        "Synthetic prompt",
                        "test"
                ))
        );
        verifyNoInteractions(jdbc);
    }
}
