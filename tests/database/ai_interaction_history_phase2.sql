BEGIN;

INSERT INTO ai_interaction_trace(trace_id, request_id, conversation_id, case_id, first_seen_at)
VALUES ('10000000-0000-0000-0000-000000000001', '20000000-0000-0000-0000-000000000001',
        '30000000-0000-0000-0000-000000000001', '40000000-0000-0000-0000-000000000001', now());

INSERT INTO ai_interaction_event(
    event_id, trace_id, event_key, event_type, actor_type, actor_code, outcome,
    occurred_at, content_redacted, content_sha256, metadata_json
) VALUES (
    '50000000-0000-0000-0000-000000000001', '10000000-0000-0000-0000-000000000001',
    'agent:test:root', 'AGENT_EXECUTION', 'AGENT', 'ROOT', 'SUCCESS', now(),
    'email [REDACTED_EMAIL]', repeat('a', 64), '{"requestId":"20000000-0000-0000-0000-000000000001"}'::jsonb
);

INSERT INTO ai_interaction_model_attempt(
    attempt_id, trace_id, agent_code, provider_code, model_code, route_kind, fallback_used,
    outcome, usage_event_id, prompt_fingerprint, started_at, completed_at, latency_ms
) VALUES (
    '60000000-0000-0000-0000-000000000001', '10000000-0000-0000-0000-000000000001',
    'ROOT', 'OLLAMA', 'test-model', 'PRIMARY', false, 'SUCCESS', null,
    repeat('b', 64), now(), now(), 0
);

INSERT INTO ai_interaction_agent_handoff(
    handoff_id, trace_id, request_id, execution_id, parent_agent_code, child_agent_code, outcome, duration_ms, occurred_at
) VALUES (
    '70000000-0000-0000-0000-000000000001', '10000000-0000-0000-0000-000000000001',
    '20000000-0000-0000-0000-000000000001', 'a0000000-0000-0000-0000-000000000001', 'ROOT', 'CHILD', 'SUCCESS', 1, now()
);

INSERT INTO ai_interaction_tool_call(
    tool_call_id, trace_id, agent_code, tool_code, outcome, duration_ms,
    arguments_redacted, result_redacted, occurred_at
) VALUES (
    '80000000-0000-0000-0000-000000000001', '10000000-0000-0000-0000-000000000001',
    'ROOT', 'LOOKUP', 'SUCCESS', 1, '{"api_key":"[REDACTED]"}'::jsonb, '{}'::jsonb, now()
);

INSERT INTO ai_interaction_feedback(
    feedback_id, trace_id, rating, category_code, comment_redacted, created_at
) VALUES (
    '90000000-0000-0000-0000-000000000001', '10000000-0000-0000-0000-000000000001',
    5, 'ACCURACY', 'good', now()
);

DO $$
BEGIN
    IF (SELECT count(*) FROM ai_interaction_trace) <> 1 THEN RAISE EXCEPTION 'trace insert failed'; END IF;
    IF (SELECT count(*) FROM ai_interaction_event) <> 1 THEN RAISE EXCEPTION 'event insert failed'; END IF;
    IF (SELECT count(*) FROM ai_interaction_model_attempt) <> 1 THEN RAISE EXCEPTION 'model attempt insert failed'; END IF;
    IF (SELECT count(*) FROM ai_interaction_agent_handoff) <> 1 THEN RAISE EXCEPTION 'handoff insert failed'; END IF;
    IF (SELECT count(*) FROM ai_interaction_tool_call) <> 1 THEN RAISE EXCEPTION 'tool call insert failed'; END IF;
    IF (SELECT count(*) FROM ai_interaction_feedback) <> 1 THEN RAISE EXCEPTION 'feedback insert failed'; END IF;
    BEGIN
        INSERT INTO ai_interaction_feedback(feedback_id, trace_id, rating, created_at)
        VALUES ('90000000-0000-0000-0000-000000000002', '10000000-0000-0000-0000-000000000001', 9, now());
        RAISE EXCEPTION 'rating constraint did not reject invalid value';
    EXCEPTION WHEN check_violation THEN
        NULL;
    END;
END $$;

ROLLBACK;
