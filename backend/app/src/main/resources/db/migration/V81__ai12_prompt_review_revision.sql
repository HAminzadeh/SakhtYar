-- Additive, no privilege changes. Preserve V76 immutable prompt and activation checks.
ALTER TABLE ai_prompt_version ADD COLUMN review_revision BIGINT NOT NULL DEFAULT 1 CHECK (review_revision > 0);
CREATE FUNCTION ai12_prompt_review_revision() RETURNS trigger LANGUAGE plpgsql SET search_path = pg_catalog, pg_temp AS $$
BEGIN
    IF TG_RELID <> 'public.ai_prompt_version'::regclass OR TG_WHEN <> 'BEFORE' OR TG_LEVEL <> 'ROW' THEN
        RAISE EXCEPTION 'AI_PROMPT_REVISION_TRIGGER_SCOPE';
    END IF;
    IF TG_OP = 'INSERT' THEN
        NEW.review_revision := 1;
    ELSE
        NEW.review_revision := OLD.review_revision + 1;
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER trg_ai12_prompt_review_revision BEFORE INSERT OR UPDATE ON ai_prompt_version
FOR EACH ROW EXECUTE FUNCTION ai12_prompt_review_revision();
REVOKE ALL ON FUNCTION ai12_prompt_review_revision() FROM PUBLIC;
-- A stale receipt must not survive candidate or active-row ABA changes.
