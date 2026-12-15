# AI-14 — Governed product automation (Candidate 01)

Baseline: `2ee721f0a9eab565763a072dc58a29ae1d629585` (`v2`), reviewed 2026-12-15. Status **PARTIAL / NO_GO**. This candidate implements a narrowly scoped manual, read-only automation admission, not a production scheduler or side-effect engine.

## Existing contracts and reuse

- `automation/AutomationPlatformService`, `AutomationPlatformController`, `AutomationStartupReporter`: existing development dependency bootstrap/repair; separate from product workflows. No new shell or repair operation is introduced and these legacy endpoints are not changed or security-certified here.
- `intelligence/WorkflowExecutor`, `ComponentRegistry`, `WorkflowDagValidator`, `WorkflowExecutionPolicy`: AI-04 validated versioned DAG, registered component permissions, deterministic order, approval/cancellation barriers and execution/step persistence. AI-14 adds admission, not a second workflow engine. `IntelligenceController` reserves AI-14 receipt namespace and the new market component against generic HTTP execution. Other existing workflow requests retain their API.
- V46 tables `intelligence_workflow_execution` and `intelligence_workflow_step`: reused, no new migration, no privileges added. Existing runtime source policy allows execution SELECT/INSERT/UPDATE and step SELECT/INSERT. Actual effective grants/transactions remain unverified.
- `DocumentReviewWorkflowComponent` and AI-08 `DocumentIntelligenceJobService`/`JobStore` (V80): reuse document ACL, owner-scoped current job, source hash, revision-bound review, existing queue, lease, retry and cancel. AI-14 checks status only; existing document UI is used for authorized draft extraction and human review. ACCEPTED means reviewed draft, not legal certification or domain registration. Restricted-runtime grants for the AI-08 job table are not present in the inspected reviewed policy; verify in disposable DB before activation.
- `MarketIntelligenceService.summary`: reuse only sample count and latest timestamp; no currency/price output, market ingest, publication, crawler, external provider, or new aggregation. `MonitoringService` already schedules market evaluation and can enqueue via `NotificationService`; those existing paths are deliberately not invoked or certified. Existing `Phase06FakeMarketFeed` and `Phase06FakeNotificationOutbox` are synthetic regression assets.
- `AgentDataAdmission`, `CaseAccessService` (through document status), `RuntimeSafety`: reuse REAL admission and emergency stop. No LLM, embedding, provider or AI tool call; AI-05 tool/egress policy is not bypassed. AI-13 ranking/negotiation remains separate and cannot be triggered by this surface.
- Roadmap `docs/roadmap/master-roadmap-Phase.md`: Phase 3 orchestration, Phase 5 market, Phase 7 legal/project execution and Phase 8 automation are relevant. The requested full 40-product-phase mapping was not found/verified; no invented mapping.

## Process catalog and rule contract

`Ai14AutomationPolicy` exposes eight versioned catalog entries, two available only if enabled. Blocked entries are informational, not runnable stubs. Owner denotes domain module, not an assigned employee. `slaSeconds=0` means not approved, not zero-duration execution. All executable templates are server-owned and contain one fixed component. Inputs are typed `Target(definition,documentId,city,periodDays)` and `Trigger(eventId,target)`. The document target is a UUID only. Market city is NFC-normalized, letters/marks/space/hyphen/ZWNJ, <=120 UTF-16 units and <=150 UTF-8 bytes; days 1–90. Canonical encoding is a bounded Base64URL market scope, not executable input. Untrusted config, arbitrary steps, expression evaluation, SQL/shell templates and prompt-based triggers are not accepted.

Manual only. `ScheduleRequest(timezone,date,time)` previews one IANA timezone instant, minute granularity, year 2000–2100. DST gap is skipped, overlap uses earlier instant. Preview does not create, persist, enqueue or activate a schedule. Event bus, recurring cron, custom rules and schedule execution are blocked pending domain admission design.

## Persistence and concurrency

1. Capture current authenticated identity and authorities, require AGENT_USE and CASE_READ (plus DOCUMENT_READ for document). Reject ROLE_TESTER, anonymous and non-REAL JDBC session. Document service revalidates current case ACL and actor-owned job.
2. Open an independent bounded JDBC-participating transaction (20 s, READ_COMMITTED). Fail closed if no transaction-bound non-autocommit JDBC connection. Acquire `pg_try_advisory_xact_lock` using fixed namespace 0x53414B4854414934, one admitted manual run per database across nodes. No blocking lock wait; busy response is retryable with same event ID.
3. Receipt key is existing `workflow_id`: `sakhtyar.ai14.v1.<SHA256(actor UTF-8)>.<event UUID>`. SHA-256 is pseudonymous, not anonymization or authentication. Owner is always obtained from the authenticated server context. `input_artifact_id` is canonical target. Same actor/event/target/version returns committed original; changed target or malformed/duplicate receipt returns conflict. Generic workflow HTTP cannot forge this prefix or directly execute the new market component. Distinct actors/event IDs have distinct keys. No untrusted owner parameters.
4. Check per-actor 10 admitted runs per rolling minute, then call existing WorkflowExecutor with fixed version 1 and one step `inspect`, timeout 20 s, STOP_WORKFLOW, empty config. The existing engine creates execution and step records. Recheck identity/authorities, REAL session, emergency stop, deadline and document ACL before returning. Existing engine writes and receipt validation share the transaction. Only the two read-only domain operations are allowed. Failure before commit rolls back execution metadata; same event can safely run again because no domain side effect occurred. Crash after commit/retry reads the original receipt. No automatic retry of authorization/schema failures. The DB advisory lock is released on transaction end.
5. History is current actor + exact canonical target + definition version, latest 20, no raw output artifacts, metrics, prices, prompts, draft or PII payload. Steps expose fixed status/reason codes and timestamps. Market stale/no-data/failed raises a local UI alert, not an outbox message. Failed checks are inspectable by history; infrastructure failures that roll back have no durable failed receipt. No persistent queue or intermediate checkpoint visible while transaction is open; this is intentional for the synchronous read-only subset. No exactly-once claim for future effectful steps.

## API and UI

Base `/api/v1/intelligence/automation`, existing security prefix AGENT_USE; defense-in-depth in service. No-store responses.

| Method | Path | Purpose |
|---|---|---|
| GET | /catalog | Feature state, catalog, scheduler=false, externalEffects=false |
| POST | /preview | Structural dry-run + current document gate status; no writes |
| POST | /schedule-preview | Pure timezone preview; no schedule |
| POST | /run | Explicit manual read-only check, event idempotency |
| POST | /history | Owner/target scoped latest 20 execution summaries |

Existing `AutomationRuntimePanel` embeds `AutomationProductPanel` with Persian/English labels, RTL, catalog, target and explicit event UUID, preview, same-event replay, history and step status. New event must be explicitly selected. Browser abort does not promise server cancellation; server stop is cooperative and transaction-bounded. No UI for arbitrary workflow definitions or effectful approval. Existing document panel retains job resume/cancel/review.

## Operational safety and acceptance

Default `sakhtyar.ai.automation.enabled=false`; existing `RuntimeSafety.stopped()` is additionally checked. Do not enable until full DB, security and E2E acceptance. No scheduler or async identity, no external notification, no outbound message, no automatic approval/publication, no real data modifications except the existing workflow audit metadata when explicitly activated. A property change needs normal configuration lifecycle; no remote pause API. Existing AI-08 jobs keep their independent controls. No migration or database rollback introduced. Source rollback cannot delete previously written workflow metadata.

Required before activation: full Maven and frontend build; disposable PostgreSQL restricted-role verification of advisory lock, transactional JDBC participation, crash/rollback and concurrent duplicate event, same event conflicting input, rate limit, case membership revocation, source scope (market aggregate currently lacks independent verified TEST-row filtering), emergency stop and no external side effects. Run existing 24 business E2E scenarios via the approved isolated workflow, and both AI-14 flows with synthetic fixtures. Future acceptance also requires real event and schedule admission, durable queue/lease/heartbeat/checkpoint for async work, authorized write/approval receipt and consent-aware internal outbox, full UI management and operational recovery. Do not use the legacy dependency bootstrap API as a product scheduler.
