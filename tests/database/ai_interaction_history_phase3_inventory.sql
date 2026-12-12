-- Read-only inspection; run as the actual runtime role in a disposable database.
-- Results are evidence, not a substitute for cross-scope adversarial tests.
SELECT current_user, r.rolsuper, r.rolbypassrls FROM pg_roles r WHERE r.rolname=current_user;
SELECT c.relname, c.relrowsecurity, c.relforcerowsecurity, pg_get_userbyid(c.relowner) AS owner,
       has_table_privilege(current_user,c.oid,'SELECT') AS can_select,
       has_table_privilege(current_user,c.oid,'INSERT') AS can_insert,
       has_table_privilege(current_user,c.oid,'UPDATE') AS can_update,
       has_table_privilege(current_user,c.oid,'DELETE') AS can_delete,
       has_table_privilege(current_user,c.oid,'TRUNCATE') AS can_truncate
FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace
WHERE n.nspname='public' AND c.relname IN ('ai_interaction_trace','ai_interaction_event','ai_interaction_model_attempt','ai_interaction_agent_handoff','ai_interaction_tool_call','ai_interaction_feedback') ORDER BY c.relname;
SELECT tablename, policyname, permissive, roles, cmd FROM pg_policies WHERE schemaname='public' AND tablename LIKE 'ai_interaction_%' ORDER BY tablename,policyname;
SELECT indexname FROM pg_indexes WHERE schemaname='public' AND indexname IN ('idx_ai_history_attempt_agent_time','idx_ai_history_attempt_outcome_time') ORDER BY indexname;
SELECT extname, extversion FROM pg_extension WHERE extname='vector';
