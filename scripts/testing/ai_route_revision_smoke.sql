\set ON_ERROR_STOP on
BEGIN;
DO $$
DECLARE rid UUID := 'f7510000-0000-0000-0000-000000000001';
BEGIN
    INSERT INTO ai_agent_route(id,agent_code,enabled) VALUES(rid,'SYNTHETIC_ROUTE_CI',false);
    UPDATE ai_agent_route SET enabled=true WHERE id=rid;
    UPDATE ai_agent_route SET enabled=false WHERE id=rid;
    IF (SELECT revision FROM ai_agent_route WHERE id=rid) IS DISTINCT FROM 3::bigint THEN RAISE EXCEPTION 'SMOKE_ROUTE_ABA'; END IF;
    IF (SELECT count(*) FROM ai_route_revision_history WHERE route_id=rid) <> 3 THEN RAISE EXCEPTION 'SMOKE_ROUTE_HISTORY'; END IF;
    IF (SELECT snapshot->>'enabled' FROM ai_route_revision_history WHERE route_id=rid AND revision=2) IS DISTINCT FROM 'true' THEN RAISE EXCEPTION 'SMOKE_ROUTE_SNAPSHOT'; END IF;
    BEGIN DELETE FROM ai_route_revision_history WHERE route_id=rid; RAISE EXCEPTION 'SMOKE_EXPECTED_DENIAL';
    EXCEPTION WHEN raise_exception THEN IF SQLERRM <> 'AI_ROUTE_HISTORY_IMMUTABLE' THEN RAISE; END IF; END;
    DELETE FROM ai_agent_route WHERE id=rid;
    IF (SELECT operation FROM ai_route_revision_history WHERE route_id=rid AND revision=4) IS DISTINCT FROM 'DELETE' THEN RAISE EXCEPTION 'SMOKE_ROUTE_TOMBSTONE'; END IF;
    BEGIN INSERT INTO ai_agent_route(id,agent_code) VALUES(rid,'SYNTHETIC_ROUTE_CI'); RAISE EXCEPTION 'SMOKE_EXPECTED_DENIAL';
    EXCEPTION WHEN unique_violation THEN NULL; END;
    RAISE NOTICE 'PASS: route revisions, ABA, immutable history and deleted-ID reuse rejection';
END;
$$;
-- Synthetic non-owner: route DML works but history and trigger function cannot be called directly.
CREATE ROLE sy_route_smoke_ci NOLOGIN;
GRANT USAGE ON SCHEMA public TO sy_route_smoke_ci;
GRANT SELECT,INSERT,UPDATE ON ai_agent_route TO sy_route_smoke_ci;
SET LOCAL ROLE sy_route_smoke_ci;
INSERT INTO ai_agent_route(id,agent_code,enabled) VALUES('f7510000-0000-0000-0000-000000000002','SYNTHETIC_RESTRICTED_ROUTE_CI',false);
UPDATE ai_agent_route SET enabled=true WHERE agent_code='SYNTHETIC_RESTRICTED_ROUTE_CI';
DO $$
BEGIN
    IF has_table_privilege(current_user,'public.ai_route_revision_history','INSERT') OR has_function_privilege(current_user,'public.ai_route_revision_after()','EXECUTE') THEN RAISE EXCEPTION 'SMOKE_DIRECT_HISTORY_PRIVILEGE'; END IF;
END;
$$;
RESET ROLE;
DO $$ BEGIN
    IF (SELECT count(*) FROM ai_route_revision_history WHERE route_id='f7510000-0000-0000-0000-000000000002') <> 2 THEN RAISE EXCEPTION 'SMOKE_RESTRICTED_HISTORY'; END IF;
END; $$;
ROLLBACK;
