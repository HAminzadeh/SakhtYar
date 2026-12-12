-- Phase 3 candidate: additive policy metadata and metadata lookup indexes.
-- Existing rows remain LEGACY_UNCLASSIFIED; no inferred ownership, retention or deletion.
-- No grants, role changes, RLS policy, data purge, or full-content activation.
ALTER TABLE ai_interaction_event
    ADD COLUMN payload_policy VARCHAR(32) NOT NULL DEFAULT 'LEGACY_UNCLASSIFIED',
    ADD COLUMN redaction_version VARCHAR(80),
    ADD COLUMN retention_until TIMESTAMPTZ,
    ADD CONSTRAINT ck_event_payload_policy_v78 CHECK (
        (payload_policy = 'LEGACY_UNCLASSIFIED' AND redaction_version IS NULL AND retention_until IS NULL)
        OR (payload_policy = 'METADATA_ONLY' AND redaction_version IS NOT NULL AND retention_until IS NULL AND content_redacted IS NULL AND content_sha256 IS NULL)
    );
ALTER TABLE ai_interaction_event ALTER COLUMN payload_policy SET DEFAULT 'METADATA_ONLY';
ALTER TABLE ai_interaction_tool_call
    ADD COLUMN payload_policy VARCHAR(32) NOT NULL DEFAULT 'LEGACY_UNCLASSIFIED',
    ADD COLUMN redaction_version VARCHAR(80),
    ADD COLUMN retention_until TIMESTAMPTZ,
    ADD CONSTRAINT ck_tool_call_payload_policy_v78 CHECK (
        (payload_policy = 'LEGACY_UNCLASSIFIED' AND redaction_version IS NULL AND retention_until IS NULL)
        OR (payload_policy = 'METADATA_ONLY' AND redaction_version IS NOT NULL AND retention_until IS NULL AND arguments_redacted = '{}'::jsonb AND result_redacted = '{}'::jsonb)
    );
ALTER TABLE ai_interaction_tool_call ALTER COLUMN payload_policy SET DEFAULT 'METADATA_ONLY';
ALTER TABLE ai_interaction_feedback
    ADD COLUMN payload_policy VARCHAR(32) NOT NULL DEFAULT 'LEGACY_UNCLASSIFIED',
    ADD COLUMN redaction_version VARCHAR(80),
    ADD COLUMN retention_until TIMESTAMPTZ,
    ADD CONSTRAINT ck_feedback_payload_policy_v78 CHECK (
        (payload_policy = 'LEGACY_UNCLASSIFIED' AND redaction_version IS NULL AND retention_until IS NULL)
        OR (payload_policy = 'METADATA_ONLY' AND redaction_version IS NOT NULL AND retention_until IS NULL AND comment_redacted IS NULL)
    );
ALTER TABLE ai_interaction_feedback ALTER COLUMN payload_policy SET DEFAULT 'METADATA_ONLY';
-- Prevent future legacy classification inserts by the runtime. No trigger or definer privilege needed:
-- this is a NOT VALID check, enforced for new/updated rows, preserving pre-V78 evidence unchanged.
ALTER TABLE ai_interaction_event ADD CONSTRAINT ck_event_new_policy_v78 CHECK (payload_policy <> 'LEGACY_UNCLASSIFIED') NOT VALID;
ALTER TABLE ai_interaction_tool_call ADD CONSTRAINT ck_tool_call_new_policy_v78 CHECK (payload_policy <> 'LEGACY_UNCLASSIFIED') NOT VALID;
ALTER TABLE ai_interaction_feedback ADD CONSTRAINT ck_feedback_new_policy_v78 CHECK (payload_policy <> 'LEGACY_UNCLASSIFIED') NOT VALID;
CREATE INDEX idx_ai_history_attempt_agent_time ON ai_interaction_model_attempt(agent_code, started_at DESC, attempt_id);
CREATE INDEX idx_ai_history_attempt_outcome_time ON ai_interaction_model_attempt(outcome, started_at DESC, attempt_id);
