# AI-08 — Advanced local document review (candidate)

## Boundaries

Existing `DocumentService` remains the source of authorized read-only MinIO access. The new case job service checks `DOCUMENT_READ`, `DOCUMENT_WRITE` for mutations, case ACL, REAL scope and editable case status. It resolves fresh account authorities through the existing `UserDetailsService` before worker I/O, periodically during work and before persisting a draft. No credentials or raw model output are stored. No model is called. The text-only `ChatInput` and disabled AI capability registry are not extended by an unreviewed vision transport.

Case drafts and expert corrections are distinct AES-256-GCM envelopes in V80, associated with job/document/source hash/version/purpose. The case document remains untouched. `ACCEPTED` is a review decision on a specific draft hash and revision, not an update to case facts, ownership, contract or regulations. Existing `/content` remains available; this worker does not retroactively quarantine objects already uploaded through that path. The scanner must accept the exact copied bytes before parsing. Scan failures block intelligence, not ordinary historic downloads.

The job table has a document/source/version/actor unique key; queue 1 worker + 8 waiting, soft per-actor durable backlog limit 20, at most 3 claimed attempts. Database CAS protects terminal writes; only transient process failures, cancellations or expired leases can be explicitly resumed under fresh admission. No automatic replay after restart and no persisted bearer token. A restarted job can be resubmitted/resumed when its lease expires; an interrupted run may require manual cancel. The 10-minute lease exceeds the 300-second child-process limit, but MinIO read timeouts are governed by existing storage configuration. The job starts only when the feature flag and operator-owned local executable paths are configured. Queue limits are per application instance. Distributed queue and complete checkpoint recovery are outside this candidate.

The `document-review-gate` Workflow component checks an existing case-document UUID under the caller's ACL. It returns `APPROVAL_REQUIRED`, `PARTIAL`, `NEEDS_INPUT`, `CANCELLED`, or an accepted draft identifier, never raw document text. It neither creates jobs nor approves or publishes a result.

Public intake is **separate** from case jobs. Admin uploads an explicitly public native PDF, previews it, then confirms the exact bundle hash. The existing `KnowledgeAiImportService.upload` performs review-only staging in its transaction. The new wrapper adds metadata-only audit in the surrounding transaction. `rules.jsonl` remains empty. No release/index call is performed. Public pending work is bounded process-memory only (8 task records, 1 running + 1 queued, 15-minute expiry); a restart loses unfinished public tasks. Existing archive SHA-256 dedup handles identical bundles. Reclassification of the same source with different metadata may produce a different archive; cross-package semantic dedup is not guaranteed. Private-signal filtering is heuristic, not de-identification or a substitute for expert inspection. The public route must never receive case material or confidential data. Existing publication governance remains authoritative.

## Activation — do not use REAL until clone acceptance

Both feature flags default to false. Configure only in an isolated disposable environment first; the installer does not change application config or start services. Environment variables corresponding to Spring properties:

| Property | Environment variable | Purpose |
|---|---|---|
| `sakhtyar.ai.document.enabled` | `SAKHTYAR_AI_DOCUMENT_ENABLED` | case job switch (default false) |
| `sakhtyar.ai.document.public-intake-enabled` | `SAKHTYAR_AI_DOCUMENT_PUBLIC_INTAKE_ENABLED` | public job switch (default false) |
| `sakhtyar.ai.document.python` | `SAKHTYAR_AI_DOCUMENT_PYTHON` | absolute approved Python executable, dependencies installed |
| `sakhtyar.ai.document.worker` | `SAKHTYAR_AI_DOCUMENT_WORKER` | absolute trusted `document_intelligence_worker.py` in repo |
| `sakhtyar.ai.document.scanner` | `SAKHTYAR_AI_DOCUMENT_SCANNER` | absolute approved ClamAV clamscan-compatible executable, current signatures |
| `sakhtyar.ai.document.ocr` | `SAKHTYAR_AI_DOCUMENT_OCR` | optional absolute local Tesseract executable with fas+eng |
| `sakhtyar.ai.document.private-work-root` | `SAKHTYAR_AI_DOCUMENT_PRIVATE_WORK_ROOT` | pre-created private encrypted volume/directory (Linux 0700, Windows restricted ACL) |
| `sakhtyar.ai.document.isolation-attested` | `SAKHTYAR_AI_DOCUMENT_ISOLATION_ATTESTED` | explicit operator attestation after OS sandbox, process/network isolation and spool ACL verification |
| `sakhtyar.ai.document.draft-key` | `SAKHTYAR_AI_DOCUMENT_DRAFT_KEY` | independently generated 32-byte random key encoded Base64; secret manager only |

No keys, paths, flags or grants are set automatically. Do not copy a synthetic test key into a deployed environment. Key lifecycle/rotation and restore are deployment responsibilities; keep old key available for old drafts until an approved re-encryption migration exists. Native subprocess isolation and network denial must be enforced at OS/container level, not assumed from the attestation flag. On Windows, restrict spool ACL and verify junction handling; do not use a shared temp directory. Hard process memory limits require the OS sandbox. The worker clears inherited environment except necessary Windows system values and private temp/home. Cleanup is best effort; after a crash reconcile private job directories without touching originals. No automated destructive cleanup or database migration is included.

V80 requires a disposable clone migration and restricted runtime role review using existing `Invoke-SakhtYar-DatabaseMigration.ps1` and `Invoke-SakhtYar-DatabaseRoleLifecycle.ps1` workflows. Source policy V80 declares minimum SELECT/INSERT/UPDATE only; reviewed runtime grants are deliberately not changed. Validate FK, CAS, lease race, encrypted rows, ACL, rollback/restore and publication isolation before enabling. Source rollback does not roll back Flyway or a database.

## API

Case: `/api/v1/documents/{documentId}/intelligence`: GET status, POST `/jobs`, POST `/jobs/{jobId}/resume`, POST `/jobs/{jobId}/cancel`, GET `/jobs/{jobId}/draft`, POST `/jobs/{jobId}/review`. Mutations use server identity, revision and, for review, draft SHA-256 and explicit expert acknowledgement plus review note. All responses no-store. No publish endpoint.

Public: `/api/v1/knowledge/admin/ai-import/public-documents`: GET `/capability`, POST multipart `/jobs` (file/title/reference/category/publicAttested), GET `/jobs/{id}`, GET `/jobs/{id}/preview`, POST `/jobs/{id}/cancel`, POST `/jobs/{id}/stage` (bundleSha256/publicAttested). Existing admin permission `USER_MANAGE` plus explicit TEST rejection. Existing manual ZIP/RAR import unchanged.

## Verified vs pending

Synthetic offline Python suite: 48 passed (36 core + 12 worker); Java standalone pure checks: 18 passed. Maven JUnit, frontend build, PostgreSQL/MinIO integration, actual ClamAV, Windows/PowerShell, role lifecycle, complete workflow resume, concurrent multi-node and Business E2E are not independently run in the delivery environment. Run the provided installer and inspect its output. AI-08 remains PARTIAL. No automatic LLM, vision, official authenticity determination, or legal contradiction/missing-clause judgment; keyword topic absence is explicitly not evidence of missing terms. OCR confidence is not field correctness. XLSX, archives as source, WebP remain unsupported for intelligence. Raster previews are at most the first eight PDF pages (bounded), Word pages remain unknown. No data migration or source push is performed.
