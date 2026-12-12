package com.sakhtyar.agents.provider;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Database-backed, immutable-by-version prompt registry.
 *
 * Only AI_MANAGE callers can create, stage or publish versions. The current
 * production version is read-only to runtime consumers. Prompt text and hashes
 * are never written to logs or exception messages.
 */
@Service
public class AiPromptRegistryService {
    private static final int MAX_PROMPT_UTF8_BYTES = 65_536;
    private static final String HASH_PATTERN = "[0-9a-f]{64}";

    private final JdbcTemplate jdbc;

    public AiPromptRegistryService(JdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    @Transactional
    public CreatedPromptVersion createDraft(PromptDraft draft) {
        String actor = requireAiManager();
        Objects.requireNonNull(draft, "draft");

        String code = normalizeCode(draft.code());
        String displayName = required(draft.displayName(), 240, "AI_PROMPT_NAME_INVALID");
        String description = optional(draft.description(), 4_000, "AI_PROMPT_DESCRIPTION_INVALID");
        String agentCode = optional(draft.agentCode(), 80, "AI_PROMPT_AGENT_INVALID");
        String changeNote = optional(draft.changeNote(), 1_000, "AI_PROMPT_CHANGE_NOTE_INVALID");
        String systemPrompt = draft.systemPrompt();

        if (systemPrompt == null || systemPrompt.isBlank()
                || systemPrompt.getBytes(StandardCharsets.UTF_8).length > MAX_PROMPT_UTF8_BYTES) {
            throw new IllegalArgumentException("AI_PROMPT_CONTENT_INVALID");
        }

        UUID candidatePromptId = UUID.randomUUID();
        jdbc.update("""
                insert into ai_prompt(id,code,agent_code,display_name,description)
                values(?,?,?,?,?)
                on conflict(code) do nothing
                """, candidatePromptId, code, agentCode, displayName, description);

        UUID promptId = jdbc.queryForObject(
                "select id from ai_prompt where code=? for update",
                UUID.class,
                code
        );
        if (promptId == null) {
            throw new IllegalStateException("AI_PROMPT_REGISTRY_UNAVAILABLE");
        }

        Integer nextVersion = jdbc.queryForObject(
                "select coalesce(max(version_no),0)+1 from ai_prompt_version where prompt_id=?",
                Integer.class,
                promptId
        );
        if (nextVersion == null || nextVersion < 1) {
            throw new IllegalStateException("AI_PROMPT_VERSION_ALLOCATION_FAILED");
        }

        UUID versionId = UUID.randomUUID();
        String hash = contentHash(systemPrompt);
        jdbc.update("""
                insert into ai_prompt_version(
                    id,prompt_id,version_no,lifecycle_status,system_prompt,
                    change_note,created_by,content_sha256
                ) values(?,?,?,'DRAFT',?,?,?,?)
                """, versionId, promptId, nextVersion, systemPrompt, changeNote, actor, hash);

        return new CreatedPromptVersion(promptId, versionId, nextVersion, hash);
    }

    @Transactional
    public void stage(UUID promptId, UUID versionId) {
        requireAiManager();
        Objects.requireNonNull(promptId, "promptId");
        Objects.requireNonNull(versionId, "versionId");
        lockPrompt(promptId);
        PromptVersion current = lockVersion(promptId, versionId);
        verifyContentHash(current.systemPrompt(), current.contentSha256());

        if (!"DRAFT".equals(current.lifecycleStatus())
                && !"ARCHIVED".equals(current.lifecycleStatus())) {
            throw new IllegalStateException("AI_PROMPT_STAGE_TRANSITION_INVALID");
        }

        int changed = jdbc.update("""
                update ai_prompt_version
                   set lifecycle_status='STAGING'
                 where id=? and prompt_id=? and lifecycle_status=?
                """, versionId, promptId, current.lifecycleStatus());
        if (changed != 1) {
            throw new IllegalStateException("AI_PROMPT_STAGE_CONFLICT");
        }
    }

    @Transactional
    public PromptVersion publish(UUID promptId, UUID versionId) {
        String actor = requireAiManager();
        Objects.requireNonNull(promptId, "promptId");
        Objects.requireNonNull(versionId, "versionId");

        lockPrompt(promptId);
        PromptVersion candidate = lockVersion(promptId, versionId);
        if (!"STAGING".equals(candidate.lifecycleStatus())) {
            throw new IllegalStateException("AI_PROMPT_PUBLISH_REQUIRES_STAGING");
        }
        verifyContentHash(candidate.systemPrompt(), candidate.contentSha256());

        // The parent-row lock serializes publishers for this prompt. The partial
        // unique index is the final database-level invariant.
        jdbc.update("""
                update ai_prompt_version
                   set lifecycle_status='ARCHIVED'
                 where prompt_id=? and lifecycle_status='PRODUCTION'
                """, promptId);

        int changed = jdbc.update("""
                update ai_prompt_version
                   set lifecycle_status='PRODUCTION',
                       activated_at=now(),
                       activated_by=?
                 where id=? and prompt_id=? and lifecycle_status='STAGING'
                """, actor, versionId, promptId);
        if (changed != 1) {
            throw new IllegalStateException("AI_PROMPT_PUBLISH_CONFLICT");
        }

        return new PromptVersion(
                candidate.id(),
                candidate.promptId(),
                candidate.versionNo(),
                "PRODUCTION",
                candidate.systemPrompt(),
                candidate.contentSha256()
        );
    }

    public void requireManagementAccess() { requireAiManager(); }

    @Transactional(readOnly = true)
    public Optional<PromptVersion> findProduction(String promptCode) {
        var admission = AiExecutionAdmission.capture();
        String code = normalizeCode(promptCode);
        List<PromptVersion> rows = jdbc.query("""
                select v.id,v.prompt_id,v.version_no,v.lifecycle_status,
                       v.system_prompt,v.content_sha256
                  from ai_prompt p
                  join ai_prompt_version v on v.prompt_id=p.id
                 where p.code=? and v.lifecycle_status='PRODUCTION'
                   and v.activated_at is not null and v.activated_by is not null
                 order by v.version_no desc
                 limit 2
                """, (rs, rowNum) -> new PromptVersion(
                        rs.getObject("id", UUID.class),
                        rs.getObject("prompt_id", UUID.class),
                        rs.getInt("version_no"),
                        rs.getString("lifecycle_status"),
                        rs.getString("system_prompt"),
                        rs.getString("content_sha256")
                ), code);

        admission.requireUnchanged();
        if (rows.size() > 1) {
            throw new IllegalStateException("AI_PROMPT_MULTIPLE_PRODUCTION_VERSIONS");
        }
        if (rows.isEmpty()) {
            return Optional.empty();
        }

        PromptVersion active = rows.get(0);
        verifyContentHash(active.systemPrompt(), active.contentSha256());
        return Optional.of(active);
    }

    private void lockPrompt(UUID promptId) {
        UUID locked = jdbc.queryForObject(
                "select id from ai_prompt where id=? for update",
                UUID.class,
                promptId
        );
        if (locked == null) {
            throw new IllegalArgumentException("AI_PROMPT_NOT_FOUND");
        }
    }

    private PromptVersion lockVersion(UUID promptId, UUID versionId) {
        List<PromptVersion> rows = jdbc.query("""
                select id,prompt_id,version_no,lifecycle_status,system_prompt,content_sha256
                  from ai_prompt_version
                 where id=? and prompt_id=?
                 for update
                """, (rs, rowNum) -> new PromptVersion(
                        rs.getObject("id", UUID.class),
                        rs.getObject("prompt_id", UUID.class),
                        rs.getInt("version_no"),
                        rs.getString("lifecycle_status"),
                        rs.getString("system_prompt"),
                        rs.getString("content_sha256")
                ), versionId, promptId);

        if (rows.size() != 1) {
            throw new IllegalArgumentException("AI_PROMPT_VERSION_NOT_FOUND");
        }
        return rows.get(0);
    }

    private static String requireAiManager() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null
                || !authentication.isAuthenticated()
                || authentication instanceof AnonymousAuthenticationToken
                || authentication.getName() == null
                || authentication.getName().isBlank()
                || authentication.getName().length() > 200
                || authentication.getAuthorities() == null
                || authentication.getAuthorities().stream().anyMatch(a ->
                        a == null || "ROLE_TESTER".equals(a.getAuthority()))
                || authentication.getAuthorities().stream().noneMatch(a ->
                        a != null && "AI_MANAGE".equals(a.getAuthority()))) {
            throw new AccessDeniedException("AI_PROMPT_MANAGE_DENIED");
        }
        return authentication.getName();
    }

    private static String normalizeCode(String value) {
        if (value == null) {
            throw new IllegalArgumentException("AI_PROMPT_CODE_INVALID");
        }
        String normalized = value.trim().toLowerCase(Locale.ROOT).replace(' ', '-');
        if (!normalized.matches("[a-z0-9][a-z0-9._-]{0,119}")) {
            throw new IllegalArgumentException("AI_PROMPT_CODE_INVALID");
        }
        return normalized;
    }

    private static String required(String value, int maxLength, String errorCode) {
        if (value == null || value.isBlank() || value.trim().length() > maxLength) {
            throw new IllegalArgumentException(errorCode);
        }
        return value.trim();
    }

    private static String optional(String value, int maxLength, String errorCode) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.length() > maxLength) {
            throw new IllegalArgumentException(errorCode);
        }
        return trimmed;
    }

    static String contentHash(String content) {
        Objects.requireNonNull(content, "content");
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(content.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA256_UNAVAILABLE", impossible);
        }
    }

    static void verifyContentHash(String content, String storedHash) {
        if (content == null || storedHash == null || !storedHash.matches(HASH_PATTERN)) {
            throw new IllegalStateException("AI_PROMPT_HASH_MISSING_OR_INVALID");
        }
        byte[] expected = contentHash(content).getBytes(StandardCharsets.US_ASCII);
        byte[] actual = storedHash.getBytes(StandardCharsets.US_ASCII);
        if (!MessageDigest.isEqual(expected, actual)) {
            throw new IllegalStateException("AI_PROMPT_HASH_MISMATCH");
        }
    }

    public record PromptDraft(
            String code,
            String agentCode,
            String displayName,
            String description,
            String systemPrompt,
            String changeNote
    ) {
    }

    public record CreatedPromptVersion(
            UUID promptId,
            UUID versionId,
            int versionNo,
            String contentSha256
    ) {
    }

    public record PromptVersion(
            UUID id,
            UUID promptId,
            int versionNo,
            String lifecycleStatus,
            String systemPrompt,
            String contentSha256
    ) {
    }
}
