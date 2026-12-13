-- Additive, review-only case document processing. No grants, no publication, no existing data changes.
CREATE TABLE case_document_intelligence_job (
    id uuid PRIMARY KEY,
    document_id uuid NOT NULL REFERENCES case_document(id) ON DELETE CASCADE,
    source_sha256 varchar(64) NOT NULL CHECK (source_sha256 ~ '^[0-9a-f]{64}$'),
    worker_version varchar(40) NOT NULL,
    requested_by varchar(150) NOT NULL,
    status varchar(24) NOT NULL CHECK (status IN ('QUEUED','RUNNING','FAILED','CANCELLED','REVIEW_REQUIRED','ACCEPTED','REJECTED')),
    revision bigint NOT NULL DEFAULT 0 CHECK (revision >= 0),
    attempts integer NOT NULL DEFAULT 0 CHECK (attempts BETWEEN 0 AND 3),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    lease_until timestamptz,
    failure_code varchar(64),
    draft_cipher bytea,
    draft_sha256 varchar(64),
    review_cipher bytea,
    review_sha256 varchar(64),
    reviewed_at timestamptz,
    CONSTRAINT uq_ai08_document_job UNIQUE (document_id, source_sha256, worker_version, requested_by),
    CONSTRAINT ck_ai08_job_lease CHECK ((status = 'RUNNING') = (lease_until IS NOT NULL)),
    CONSTRAINT ck_ai08_draft CHECK (
        (status IN ('REVIEW_REQUIRED','ACCEPTED','REJECTED') AND draft_cipher IS NOT NULL AND
         draft_sha256 IS NOT NULL AND draft_sha256 ~ '^[0-9a-f]{64}$' AND octet_length(draft_cipher) BETWEEN 29 AND 4194332)
        OR (status NOT IN ('REVIEW_REQUIRED','ACCEPTED','REJECTED') AND draft_cipher IS NULL AND draft_sha256 IS NULL)),
    CONSTRAINT ck_ai08_review CHECK (
        (status IN ('ACCEPTED','REJECTED') AND review_cipher IS NOT NULL AND review_sha256 IS NOT NULL
          AND review_sha256 ~ '^[0-9a-f]{64}$' AND reviewed_at IS NOT NULL AND octet_length(review_cipher) BETWEEN 29 AND 65536)
        OR (status NOT IN ('ACCEPTED','REJECTED') AND review_cipher IS NULL AND review_sha256 IS NULL AND reviewed_at IS NULL))
);
CREATE INDEX idx_ai08_job_document ON case_document_intelligence_job(document_id, requested_by, updated_at DESC);
CREATE INDEX idx_ai08_job_lease ON case_document_intelligence_job(lease_until) WHERE status = 'RUNNING';
