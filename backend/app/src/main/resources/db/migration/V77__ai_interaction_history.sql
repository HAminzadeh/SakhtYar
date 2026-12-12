-- AI Interaction History (Phase 2)
-- Append-only evidence. Existing agent_message, agent_run, ai_usage_event and audit_event remain authoritative.
-- No runtime grants are issued here; the reviewed runtime-role lifecycle owns all grants.

CREATE TABLE ai_interaction_trace (
    trace_id UUID PRIMARY KEY,
    request_id UUID,
    conversation_id UUID,
    case_id UUID,
    first_seen_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX idx_ai_interaction_trace_case_seen
    ON ai_interaction_trace(case_id, first_seen_at DESC);
CREATE INDEX idx_ai_interaction_trace_conversation_seen
    ON ai_interaction_trace(conversation_id, first_seen_at DESC);
CREATE INDEX idx_ai_interaction_trace_request
    ON ai_interaction_trace(request_id);

CREATE TABLE ai_interaction_event (
    event_id UUID PRIMARY KEY,
    trace_id UUID NOT NULL REFERENCES ai_interaction_trace(trace_id) ON DELETE RESTRICT,
    event_key VARCHAR(180) NOT NULL,
    event_type VARCHAR(40) NOT NULL CHECK (event_type IN (
        'AGENT_EXECUTION', 'MODEL_ATTEMPT', 'CONVERSATION_MESSAGE', 'TOOL_CALL', 'USER_FEEDBACK'
    )),
    actor_type VARCHAR(30) NOT NULL,
    actor_code VARCHAR(80) NOT NULL,
    parent_actor_code VARCHAR(80),
    related_entity_id UUID,
    outcome VARCHAR(24) NOT NULL CHECK (outcome IN (
        'SUCCESS', 'FAILED', 'REJECTED', 'CANCELLED', 'RECORDED', 'PARTIAL', 'UNKNOWN'
    )),
    duration_ms BIGINT CHECK (duration_ms IS NULL OR duration_ms >= 0),
    occurred_at TIMESTAMPTZ NOT NULL,
    content_redacted TEXT,
    content_sha256 CHAR(64) CHECK (content_sha256 IS NULL OR content_sha256 ~ '^[0-9a-f]{64}$'),
    metadata_json JSONB NOT NULL DEFAULT '{}'::jsonb,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_ai_interaction_event_trace_key UNIQUE (trace_id, event_key)
);

CREATE INDEX idx_ai_interaction_event_trace_time
    ON ai_interaction_event(trace_id, occurred_at, event_id);
CREATE INDEX idx_ai_interaction_event_related
    ON ai_interaction_event(related_entity_id) WHERE related_entity_id IS NOT NULL;
CREATE INDEX idx_ai_interaction_event_type_time
    ON ai_interaction_event(event_type, occurred_at DESC);

CREATE TABLE ai_interaction_model_attempt (
    attempt_id UUID PRIMARY KEY,
    trace_id UUID NOT NULL REFERENCES ai_interaction_trace(trace_id) ON DELETE RESTRICT,
    agent_code VARCHAR(64) NOT NULL,
    provider_code VARCHAR(64) NOT NULL,
    model_code VARCHAR(128) NOT NULL,
    route_kind VARCHAR(32) NOT NULL,
    fallback_used BOOLEAN NOT NULL,
    outcome VARCHAR(20) NOT NULL CHECK (outcome IN ('SUCCESS', 'FAILED', 'REJECTED', 'CANCELLED', 'RECORDED', 'PARTIAL', 'UNKNOWN')),
    usage_event_id UUID,
    prompt_fingerprint CHAR(64) NOT NULL CHECK (prompt_fingerprint ~ '^[0-9a-f]{64}$'),
    error_code VARCHAR(96),
    started_at TIMESTAMPTZ NOT NULL,
    completed_at TIMESTAMPTZ NOT NULL,
    latency_ms BIGINT NOT NULL CHECK (latency_ms >= 0),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_ai_interaction_attempt_time CHECK (completed_at >= started_at)
);

CREATE INDEX idx_ai_interaction_attempt_trace_time
    ON ai_interaction_model_attempt(trace_id, started_at);
CREATE INDEX idx_ai_interaction_attempt_provider_model
    ON ai_interaction_model_attempt(provider_code, model_code, started_at DESC);
CREATE INDEX idx_ai_interaction_attempt_usage
    ON ai_interaction_model_attempt(usage_event_id) WHERE usage_event_id IS NOT NULL;

CREATE TABLE ai_interaction_agent_handoff (
    handoff_id UUID PRIMARY KEY,
    trace_id UUID NOT NULL REFERENCES ai_interaction_trace(trace_id) ON DELETE RESTRICT,
    request_id UUID NOT NULL,
    execution_id UUID NOT NULL,
    parent_agent_code VARCHAR(64) NOT NULL,
    child_agent_code VARCHAR(64) NOT NULL,
    outcome VARCHAR(20) NOT NULL CHECK (outcome IN ('SUCCESS', 'FAILED', 'REJECTED', 'CANCELLED', 'RECORDED', 'PARTIAL', 'UNKNOWN')),
    duration_ms BIGINT NOT NULL CHECK (duration_ms >= 0),
    occurred_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT ck_ai_interaction_handoff_distinct CHECK (parent_agent_code <> child_agent_code)
);

CREATE INDEX idx_ai_interaction_handoff_trace_time
    ON ai_interaction_agent_handoff(trace_id, occurred_at);
CREATE INDEX idx_ai_interaction_handoff_request
    ON ai_interaction_agent_handoff(request_id);
CREATE INDEX idx_ai_interaction_handoff_execution
    ON ai_interaction_agent_handoff(execution_id);

CREATE TABLE ai_interaction_tool_call (
    tool_call_id UUID PRIMARY KEY,
    trace_id UUID NOT NULL REFERENCES ai_interaction_trace(trace_id) ON DELETE RESTRICT,
    conversation_id UUID,
    case_id UUID,
    agent_code VARCHAR(64) NOT NULL,
    tool_code VARCHAR(64) NOT NULL,
    outcome VARCHAR(20) NOT NULL CHECK (outcome IN ('SUCCESS', 'FAILED', 'REJECTED', 'CANCELLED', 'RECORDED', 'PARTIAL', 'UNKNOWN')),
    duration_ms BIGINT NOT NULL CHECK (duration_ms >= 0),
    arguments_redacted JSONB NOT NULL DEFAULT '{}'::jsonb,
    result_redacted JSONB NOT NULL DEFAULT '{}'::jsonb,
    occurred_at TIMESTAMPTZ NOT NULL
);

CREATE INDEX idx_ai_interaction_tool_trace_time
    ON ai_interaction_tool_call(trace_id, occurred_at);
CREATE INDEX idx_ai_interaction_tool_case_time
    ON ai_interaction_tool_call(case_id, occurred_at DESC) WHERE case_id IS NOT NULL;

CREATE TABLE ai_interaction_feedback (
    feedback_id UUID PRIMARY KEY,
    trace_id UUID NOT NULL REFERENCES ai_interaction_trace(trace_id) ON DELETE RESTRICT,
    conversation_id UUID,
    case_id UUID,
    rating SMALLINT NOT NULL CHECK (rating BETWEEN 1 AND 5),
    category_code VARCHAR(64),
    comment_redacted TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX idx_ai_interaction_feedback_trace
    ON ai_interaction_feedback(trace_id, created_at);
CREATE INDEX idx_ai_interaction_feedback_case
    ON ai_interaction_feedback(case_id, created_at DESC) WHERE case_id IS NOT NULL;

COMMENT ON TABLE ai_interaction_trace IS 'Correlation root for one agent/AI execution; no duplicate user message or token ledger.';
COMMENT ON TABLE ai_interaction_event IS 'Append-only redacted event timeline for agents, model attempts, messages, tools and feedback.';
COMMENT ON TABLE ai_interaction_model_attempt IS 'Provider/model attempt metadata linked to ai_usage_event; usage remains authoritative in ai_usage_event.';
COMMENT ON TABLE ai_interaction_agent_handoff IS 'Parent-child Agent handoff edges within a trace.';
COMMENT ON TABLE ai_interaction_tool_call IS 'Redacted tool input/output metadata; never stores unredacted secrets.';
COMMENT ON TABLE ai_interaction_feedback IS 'User feedback with bounded rating and redacted optional comment.';
