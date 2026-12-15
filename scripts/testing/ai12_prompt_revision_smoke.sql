-- Execute ONLY against the disposable CI clone, after Flyway V81. Always roll back synthetic data.
BEGIN;
DO $$
DECLARE p uuid := gen_random_uuid(); v uuid := gen_random_uuid(); r bigint;
BEGIN
  INSERT INTO ai_prompt(id,code,display_name) VALUES (p,'ai12-fixture-'||p::text,'AI12 synthetic');
  INSERT INTO ai_prompt_version(id,prompt_id,version_no,lifecycle_status,system_prompt,content_sha256,review_revision)
  VALUES(v,p,1,'DRAFT','synthetic',encode(sha256(convert_to('synthetic','UTF8')),'hex'),999);
  SELECT review_revision INTO r FROM ai_prompt_version WHERE id=v;
  IF r<>1 THEN RAISE EXCEPTION 'AI12_INITIAL_REVISION'; END IF;
  UPDATE ai_prompt_version SET lifecycle_status='STAGING',review_revision=1 WHERE id=v;
  SELECT review_revision INTO r FROM ai_prompt_version WHERE id=v;
  IF r<>2 THEN RAISE EXCEPTION 'AI12_STAGE_REVISION'; END IF;
  UPDATE ai_prompt_version SET lifecycle_status='DRAFT' WHERE id=v;
  SELECT review_revision INTO r FROM ai_prompt_version WHERE id=v;
  IF r<>3 THEN RAISE EXCEPTION 'AI12_ABA_REVISION'; END IF;
  BEGIN
    UPDATE ai_prompt_version SET system_prompt='tampered' WHERE id=v;
    RAISE EXCEPTION 'AI12_IMMUTABLE_TRIGGER_NOT_ENFORCED';
  EXCEPTION WHEN raise_exception THEN
    IF SQLERRM <> 'AI_PROMPT_CONTENT_HASH_MISMATCH' AND SQLERRM <> 'AI_PROMPT_VERSION_CONTENT_IMMUTABLE' THEN RAISE; END IF;
  END;
  SELECT review_revision INTO r FROM ai_prompt_version WHERE id=v;
  IF r<>3 THEN RAISE EXCEPTION 'AI12_FAILED_CHANGE_REVISION'; END IF;
END $$;
ROLLBACK;
