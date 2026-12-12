# AI Interaction History — Phase 3 security foundation candidate

Base: `819a9d21676d2dd07bdfcbf741ae999864d13f2f` (`v2`). **Not final acceptance; not production-ready.** No new module, endpoint, provider or grant. Phase 2 ledgers remain authoritative. Default recording is deliberately changed to metadata-only until the read ACL, retention lifecycle and explicit payload admission are verified. Original agent_message, ai_usage_event, agent_run and audit_event behavior remains unchanged by this patch.

## Security & privacy model
- V78 preserves V77 and labels existing event/tool/feedback rows `LEGACY_UNCLASSIFIED`. No data purge or inference of scope/ownership. A NOT VALID constraint rejects new legacy classifications while preserving existing rows. It also rejects updates to legacy rows until an approved future lifecycle migration addresses those constraints. Old application versions writing payloads will fail to record after V78; apply coordinated application/migration rollout, not an isolated production migration. Metadata-only records must have version and no payload/hash; tool payload objects must be empty.
- `HistoryContentPolicy`: operation-specific mode contract. The recorder accepts only `METADATA_ONLY` at startup; redacted/full configurations fail closed. The redaction helper supports synthetic testing only until retention and authorization are admitted. It normalizes digits, bounds recursion/collection counts/input, masks common patterns and omits arbitrary numbers. Free-form redaction cannot guarantee removal of all PII or secrets. No original content hash is added. Existing model prompt fingerprint is unchanged; review its threat model separately.
- `HistoryPayloadCrypto`: AES/GCM authenticated encryption, 96-bit random nonce, AAD binds trace/event/purpose/policy/key version, external KeyProvider interface, fail closed for absent key, rotation primitive. No key store, ciphertext persistence, re-encryption worker or full-mode admission is activated. Key lifecycle, nonce budget and secret exclusion require operator/security review.
- Legacy content and metadata still require access restriction. Do not enable a new history read endpoint or treat metadata-only as anonymization. Existing configuration enabling the V77 recorder is not changed by this patch.

## RLS/ACL matrix and blockers
| Scope | Required binding | Status |
|---|---|---|
| Actor | Actual SecurityContext and AgentDataAdmission.requireActor | existing agent-side check; not propagated to history |
| Case | CaseAccessService.requireRead and ownedConversation | existing REAL-only checks; not RLS |
| Conversation | AgentConversationService.requireConversation | existing owner/Case guard; not history read admission |
| Workspace | SimulationWorkspaceAuthorizationService.requireActiveOwner | TEST workspace owner service exists; not a shared history binding |
| Execution mode | verified server-bound REAL/TEST identity | not carried by AgentExecutionScope/recorder port |
| Admin/support/export | explicit scoped permission plus immutable audit | BLOCKED |
| Direct SQL | non-owner, NOBYPASSRLS runtime; FORCE RLS on six tables with trusted binding | BLOCKED |

Do not treat arbitrary custom PostgreSQL GUCs as credentials: a shared runtime login can set them itself. A future adapter must derive the scope from the authenticated server, tie it to the transaction, reject mismatched trace IDs, and prove direct SQL isolation with the actual login or an independently authenticated DB boundary. Do not assign scope to legacy traces from unverified values. Verify missing, forged, expired and pooled contexts, cross-case/workspace and mode mismatch, role ownership, BYPASSRLS and admin/support audit. No RLS migration is included here because it would either deny existing valid recorder writes without a binding or create a falsely secure bypassable policy. The read-only inventory SQL reports actual flags/privileges without row data.

## Retention and deletion
`retention_until` is added for explicit future approved payload policy. No expiration job, legal hold, delete privilege, crypto-shredding or legacy backfill is enabled. `HistoryContentPolicy` requires explicit retention for the pure redacted mode but the recorder rejects that mode. Legal/product owners must decide retention durations, eligible data, legal hold precedence, derived deletion and backup handling. A separate reviewed maintenance role/transaction is necessary; runtime remains append-only. A later migration must safely handle legacy NOT VALID checks before any approved cleanup. Never use DROP/TRUNCATE.

## Query / reporting / analytics
V78 adds agent/time and outcome/time indexes, candidates pending write cost and EXPLAIN ANALYZE. There is no public query API, text search, export, cursor pagination or token/cost reporting yet. `HistoryAttemptStatistics` is a bounded pure nearest-rank aggregation helper over **already authorized** metadata. It has no authorization or DB access of its own. It must not be used on unrestricted rows. Fallback count does not equal retry count; token and cost authority stays ai_usage_event. No guessed cost. No model invocation, clustering, golden dataset generation, vector index, training or cross-case analysis. AiCapabilityPort stays subject to its existing disabled/admission policy.

## Embedding ADR (deferred)
Do not enable pgvector until actual PostgreSQL/CI extension/version, data permission, case/workspace isolation, deletion linkage, query volume and comparative HNSW/IVFFlat benchmark are proven. Use authorized/redacted content only; no training without explicit human approval. Track derivation/model/policy and suppress revoked or deleted source records.

## PRE-04 / PRE-05 and acceptance
Do not overwrite AI03-PRE05-acceptance-ledger.csv. Installer exports a sidecar of its exact IDs and historical statuses; no acceptance upgraded. Source plans contain 24 E2E IDs; registry requires FULL_BUSINESS_E2E and verified HTTP+/HTTP-/DB/browser artifacts for PASS. Source labels alone are not runtime evidence. Runtime startup/shutdown, true business E2E, live Prometheus scrape, trace chain, audit persistence, real role separation, security filter chain and performance/outage/recovery remain blocked or not run. No SLO is invented. Existing CI success on an earlier SHA is not proof of this candidate.

## Local verification and limitations
Installer verifies ZIP/member hashes, exact Git base, target cleanliness and V78 availability, backs up originals, installs files, runs scoped Maven verify with output, and optionally exercises V77/V78 in a disposable isolated PostgreSQL 17 container with actual synthetic runtime login if Docker and cached image are available. It does not invoke migrations against the application DB, start application services, invoke providers, perform a commit/push or claim production acceptance. Full Maven, Docker and PowerShell 5.1 were not available in the authoring environment; only standalone Java 21 tests and installer Python tests were executed there. See delivery report for actual evidence. Never share unreviewed local logs.
