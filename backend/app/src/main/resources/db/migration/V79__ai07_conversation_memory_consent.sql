-- AI-07 candidate: explicit, default-off conversation-memory consent.
-- No copies of messages, grants, backfill, model calls, or destructive DDL.
ALTER TABLE agent_conversation
    ADD COLUMN memory_revision BIGINT NOT NULL DEFAULT 0,
    ADD COLUMN memory_enabled_since TIMESTAMPTZ,
    ADD COLUMN memory_retention_days INTEGER,
    ADD CONSTRAINT ck_agent_conversation_memory_consent CHECK (
        memory_revision >= 0 AND (
            (memory_enabled_since IS NULL AND memory_retention_days IS NULL)
            OR (memory_enabled_since IS NOT NULL AND memory_retention_days IS NOT NULL
                AND memory_retention_days BETWEEN 1 AND 30)
        )
    );
CREATE INDEX idx_agent_message_memory_order ON agent_message(conversation_id, created_at DESC, id DESC);
