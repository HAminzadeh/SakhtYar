-- Disposable database ONLY. Synthetic legacy row to prove additive migration behavior.
INSERT INTO ai_interaction_trace(trace_id) VALUES ('00000000-0000-4000-8000-000000000001');
INSERT INTO ai_interaction_event(event_id, trace_id, event_key, event_type, actor_type, actor_code, outcome, occurred_at, content_redacted)
VALUES ('00000000-0000-4000-8000-000000000002','00000000-0000-4000-8000-000000000001','synthetic:legacy','CONVERSATION_MESSAGE','USER','USER_MESSAGE','RECORDED',now(),'synthetic legacy text');
