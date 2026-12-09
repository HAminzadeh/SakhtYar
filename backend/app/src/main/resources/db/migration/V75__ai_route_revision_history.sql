-- Additive route-only revision history. No provider/model/prompt versioning is claimed.
ALTER TABLE ai_agent_route ADD COLUMN revision BIGINT NOT NULL DEFAULT 1 CHECK (revision > 0);
CREATE TABLE ai_route_revision_history (
    route_id UUID NOT NULL,
    revision BIGINT NOT NULL CHECK (revision > 0),
    operation VARCHAR(10) NOT NULL CHECK (operation IN ('BASELINE','INSERT','UPDATE','DELETE')),
    snapshot JSONB NOT NULL,
    recorded_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    database_actor NAME NOT NULL DEFAULT session_user,
    PRIMARY KEY (route_id, revision)
);
INSERT INTO ai_route_revision_history(route_id,revision,operation,snapshot)
SELECT id,revision,'BASELINE',to_jsonb(r) FROM ai_agent_route r;
CREATE FUNCTION ai_route_revision_before() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP='INSERT' THEN
        NEW.revision := 1;
    ELSE
        IF NEW.id IS DISTINCT FROM OLD.id THEN RAISE EXCEPTION 'AI_ROUTE_ID_IMMUTABLE'; END IF;
        NEW.revision := OLD.revision+1;
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER trg_ai_route_revision_before BEFORE INSERT OR UPDATE ON ai_agent_route
FOR EACH ROW EXECUTE FUNCTION ai_route_revision_before();
CREATE FUNCTION ai_route_revision_after() RETURNS trigger LANGUAGE plpgsql
SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
BEGIN
    IF TG_RELID <> 'public.ai_agent_route'::regclass OR TG_WHEN <> 'AFTER' OR TG_LEVEL <> 'ROW' THEN
        RAISE EXCEPTION 'AI_ROUTE_HISTORY_TRIGGER_SCOPE';
    END IF;
    IF TG_OP='DELETE' THEN
        INSERT INTO public.ai_route_revision_history(route_id,revision,operation,snapshot)
        VALUES(OLD.id,OLD.revision+1,'DELETE',to_jsonb(OLD));
        RETURN OLD;
    END IF;
    INSERT INTO public.ai_route_revision_history(route_id,revision,operation,snapshot)
    VALUES(NEW.id,NEW.revision,TG_OP,to_jsonb(NEW));
    RETURN NEW;
END;
$$;
CREATE TRIGGER trg_ai_route_revision_after AFTER INSERT OR UPDATE OR DELETE ON ai_agent_route
FOR EACH ROW EXECUTE FUNCTION ai_route_revision_after();
CREATE FUNCTION ai_route_history_immutable() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'AI_ROUTE_HISTORY_IMMUTABLE';
END;
$$;
CREATE TRIGGER trg_ai_route_history_immutable BEFORE UPDATE OR DELETE ON ai_route_revision_history
FOR EACH ROW EXECUTE FUNCTION ai_route_history_immutable();
-- Database actor is the session identity, NOT the authenticated application user.
-- Optimistic write API and authorized rollback are separate pending work.
REVOKE ALL ON FUNCTION ai_route_revision_before() FROM PUBLIC;
REVOKE ALL ON FUNCTION ai_route_revision_after() FROM PUBLIC;
REVOKE ALL ON FUNCTION ai_route_history_immutable() FROM PUBLIC;
REVOKE ALL ON TABLE ai_route_revision_history FROM PUBLIC;
