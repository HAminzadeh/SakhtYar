-- PRE-02: integrity, immutable content and controlled prompt publication.
-- PostgreSQL 17 provides sha256(bytea) as a built-in binary-string function.

ALTER TABLE ai_prompt_version
    ADD COLUMN content_sha256 VARCHAR(64),
    ADD COLUMN activated_at TIMESTAMPTZ,
    ADD COLUMN activated_by VARCHAR(200);

UPDATE ai_prompt_version
   SET content_sha256 = encode(sha256(convert_to(system_prompt, 'UTF8')), 'hex')
 WHERE content_sha256 IS NULL;

-- Legacy PRODUCTION rows have no verified publication event; leave activation metadata NULL.
-- They are not consumed by the new runtime resolver until explicitly published.

ALTER TABLE ai_prompt_version
    ALTER COLUMN content_sha256 SET NOT NULL;

ALTER TABLE ai_prompt_version
    ADD CONSTRAINT chk_ai_prompt_content_sha256
    CHECK (content_sha256 ~ '^[0-9a-f]{64}$');

DO $$
BEGIN
    IF EXISTS (
        SELECT prompt_id
          FROM ai_prompt_version
         WHERE lifecycle_status = 'PRODUCTION'
         GROUP BY prompt_id
        HAVING COUNT(*) > 1
    ) THEN
        RAISE EXCEPTION 'AI_PROMPT_MULTIPLE_PRODUCTION_VERSIONS: reconcile prompt versions before V76';
    END IF;
END;
$$;

CREATE UNIQUE INDEX uq_ai_prompt_one_production_version
    ON ai_prompt_version(prompt_id)
    WHERE lifecycle_status = 'PRODUCTION';

CREATE OR REPLACE FUNCTION guard_ai_prompt_version_integrity()
RETURNS trigger
LANGUAGE plpgsql
AS $$
BEGIN
    IF NEW.content_sha256 IS DISTINCT FROM
       encode(sha256(convert_to(NEW.system_prompt, 'UTF8')), 'hex') THEN
        RAISE EXCEPTION 'AI_PROMPT_CONTENT_HASH_MISMATCH';
    END IF;

    IF TG_OP = 'INSERT' THEN
        IF NEW.lifecycle_status <> 'DRAFT' OR NEW.activated_at IS NOT NULL OR NEW.activated_by IS NOT NULL THEN
            RAISE EXCEPTION 'AI_PROMPT_MUST_START_AS_DRAFT';
        END IF;
        RETURN NEW;
    END IF;

    IF (
           NEW.prompt_id IS DISTINCT FROM OLD.prompt_id
           OR NEW.version_no IS DISTINCT FROM OLD.version_no
           OR NEW.system_prompt IS DISTINCT FROM OLD.system_prompt
           OR NEW.content_sha256 IS DISTINCT FROM OLD.content_sha256
           OR NEW.created_by IS DISTINCT FROM OLD.created_by
           OR NEW.created_at IS DISTINCT FROM OLD.created_at
           OR NEW.id IS DISTINCT FROM OLD.id
       ) THEN
        RAISE EXCEPTION 'AI_PROMPT_VERSION_CONTENT_IMMUTABLE';
    END IF;

    IF OLD.lifecycle_status = 'DRAFT'
       AND NEW.lifecycle_status NOT IN ('DRAFT', 'STAGING') THEN
        RAISE EXCEPTION 'AI_PROMPT_INVALID_LIFECYCLE_TRANSITION';
    ELSIF OLD.lifecycle_status = 'STAGING'
       AND NEW.lifecycle_status NOT IN ('STAGING', 'DRAFT', 'PRODUCTION') THEN
        RAISE EXCEPTION 'AI_PROMPT_INVALID_LIFECYCLE_TRANSITION';
    ELSIF OLD.lifecycle_status = 'PRODUCTION'
       AND NEW.lifecycle_status NOT IN ('PRODUCTION', 'ARCHIVED') THEN
        RAISE EXCEPTION 'AI_PROMPT_INVALID_LIFECYCLE_TRANSITION';
    ELSIF OLD.lifecycle_status = 'ARCHIVED'
       AND NEW.lifecycle_status NOT IN ('ARCHIVED', 'STAGING') THEN
        RAISE EXCEPTION 'AI_PROMPT_INVALID_LIFECYCLE_TRANSITION';
    END IF;

    IF NOT (OLD.lifecycle_status = 'STAGING' AND NEW.lifecycle_status = 'PRODUCTION')
       AND (NEW.activated_at IS DISTINCT FROM OLD.activated_at OR NEW.activated_by IS DISTINCT FROM OLD.activated_by) THEN
        RAISE EXCEPTION 'AI_PROMPT_ACTIVATION_METADATA_IMMUTABLE';
    END IF;

    IF OLD.lifecycle_status = 'STAGING' AND NEW.lifecycle_status = 'PRODUCTION'
       AND (NEW.activated_at IS NULL OR NEW.activated_by IS NULL OR NEW.activated_by = '') THEN
        RAISE EXCEPTION 'AI_PROMPT_ACTIVATION_AUDIT_REQUIRED';
    END IF;

    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_ai_prompt_version_integrity
BEFORE INSERT OR UPDATE ON ai_prompt_version
FOR EACH ROW
EXECUTE FUNCTION guard_ai_prompt_version_integrity();
