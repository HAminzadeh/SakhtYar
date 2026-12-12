-- Disposable test fixture ONLY; run via actual restricted login in container.
BEGIN;
DO $checks$
DECLARE denied boolean;
BEGIN
 IF current_user <> 'sakhtyar_runtime' OR EXISTS (SELECT 1 FROM pg_roles WHERE rolname=current_user AND (rolsuper OR rolbypassrls OR rolcreaterole OR rolcreatedb)) THEN
  RAISE EXCEPTION 'Runtime role invalid'; END IF;
 IF NOT EXISTS (SELECT 1 FROM ai_interaction_event WHERE event_key='synthetic:legacy' AND payload_policy='LEGACY_UNCLASSIFIED' AND content_redacted='synthetic legacy text') THEN
  RAISE EXCEPTION 'Legacy row not preserved'; END IF;
 INSERT INTO ai_interaction_event(event_id, trace_id, event_key, event_type, actor_type, actor_code, outcome, occurred_at, payload_policy, redaction_version)
 VALUES ('00000000-0000-4000-8000-000000000003','00000000-0000-4000-8000-000000000001','synthetic:new','CONVERSATION_MESSAGE','USER','USER_MESSAGE','RECORDED',now(),'METADATA_ONLY','history-redaction-v2');
 denied:=false;
 BEGIN
  INSERT INTO ai_interaction_event(event_id, trace_id, event_key, event_type, actor_type, actor_code, outcome, occurred_at, content_redacted, payload_policy, redaction_version)
  VALUES ('00000000-0000-4000-8000-000000000004','00000000-0000-4000-8000-000000000001','synthetic:bad','CONVERSATION_MESSAGE','USER','USER_MESSAGE','RECORDED',now(),'synthetic rejected','METADATA_ONLY','history-redaction-v2');
 EXCEPTION WHEN check_violation THEN denied:=true; END;
 IF NOT denied THEN RAISE EXCEPTION 'Payload constraint failed'; END IF;
 denied:=false;
 BEGIN
  INSERT INTO ai_interaction_feedback(feedback_id, trace_id, rating, payload_policy)
  VALUES ('00000000-0000-4000-8000-000000000005','00000000-0000-4000-8000-000000000001',3,'LEGACY_UNCLASSIFIED');
 EXCEPTION WHEN check_violation THEN denied:=true; END;
 IF NOT denied THEN RAISE EXCEPTION 'New legacy row admitted'; END IF;
 denied:=false;
 BEGIN
  INSERT INTO ai_interaction_tool_call(tool_call_id,trace_id,agent_code,tool_code,outcome,duration_ms,arguments_redacted,occurred_at,payload_policy,redaction_version)
  VALUES ('00000000-0000-4000-8000-000000000006','00000000-0000-4000-8000-000000000001','A','T','SUCCESS',0,'{"synthetic":true}'::jsonb,now(),'METADATA_ONLY','history-redaction-v2');
 EXCEPTION WHEN check_violation THEN denied:=true; END;
 IF NOT denied THEN RAISE EXCEPTION 'Tool payload constraint failed'; END IF;
 denied:=false;
 BEGIN
  INSERT INTO ai_interaction_feedback(feedback_id, trace_id, rating, comment_redacted,payload_policy,redaction_version)
  VALUES ('00000000-0000-4000-8000-000000000007','00000000-0000-4000-8000-000000000001',3,'synthetic rejected','METADATA_ONLY','history-redaction-v2');
 EXCEPTION WHEN check_violation THEN denied:=true; END;
 IF NOT denied THEN RAISE EXCEPTION 'Feedback payload constraint failed'; END IF;
 IF EXISTS (SELECT 1 FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace WHERE n.nspname='public' AND c.relname IN ('ai_interaction_trace','ai_interaction_event','ai_interaction_model_attempt','ai_interaction_agent_handoff','ai_interaction_tool_call','ai_interaction_feedback') AND (has_table_privilege(current_user,c.oid,'UPDATE') OR has_table_privilege(current_user,c.oid,'DELETE') OR has_table_privilege(current_user,c.oid,'TRUNCATE') OR pg_get_userbyid(c.relowner)=current_user)) THEN
  RAISE EXCEPTION 'Runtime append-only privilege check failed'; END IF;
 denied:=false;
 BEGIN UPDATE ai_interaction_event SET outcome='FAILED' WHERE event_key='synthetic:new';
 EXCEPTION WHEN insufficient_privilege THEN denied:=true; END;
 IF NOT denied THEN RAISE EXCEPTION 'Runtime update permitted'; END IF;
 RAISE NOTICE 'PASS synthetic restricted login and V78 policy constraints; RLS NOT asserted';
END; $checks$;
ROLLBACK;
