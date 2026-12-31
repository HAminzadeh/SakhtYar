# UKG-03 FINAL AUTO-04 — engineering read API, Agent and operations panel

Base: `36e124a2d113bce9f17dd32145906a5917292313` (v2).
State: PARTIAL_NO_GO; publicationAllowed=false. Engineering draft only.

## Architecture and scope

The local/dev-only lifecycle exposes a process-local, bounded read view **only after**
a successful durable AUTO-03 CAS. No reading/initializing Neo4j on HTTP requests,
no direct PostgreSQL request path, no new role or DB mutation. The runtime keeps the
latest and previous distinct validated snapshots; the Neo4j history stays intact.
Before the first successful sync the read API returns no available snapshot.
No-op renews the observation timestamp. Failed sync, changed dev source and age
make the read model stale. Age limit is max(90 seconds, 3 * sync interval).
Source changes stay flagged until a new process/build; they are not promoted to compiled evidence.

The API exposes stable graph IDs, content hashes, hashed relative paths and blob
hashes, line ranges, extractor versions, confidence and edge witness hashes.
The existing manifest intentionally contains no plaintext symbol or path index;
search is by category and exact fact ID/content hash, not free-text symbol name.
Evidence without source location is represented as null, not fabricated.
Snapshot identifiers bind revision and content; unknown/foreign IDs are unavailable.
Only local project scope is enabled. Historical reads are limited to the preceding
process-local snapshot, marked stale; long-term history API is not enabled.
Impact returns direction-aware inbound paths, confidence per edge, hash witnesses and
reachable test facts, never proof of runtime dispatch, test coverage or completeness.
No graph mutation, raw Cypher/SQL or publication API is exposed.

## API (all /api/v1/admin/operations/engineering)

See AUTO-04-openapi.yaml. GET status, snapshots, facts, evidence, diff, impact,
agent/context; POST retry. All are local/dev only. The existing Spring Security
chain checks privileges, and the request guard independently requires OPERATIONS_READ.
Retry additionally requires USER_MANAGE and uses the existing single-flight scheduler
with a 30-second cooldown; acceptance means queued, not sync passed. Existing CSRF
handling is retained. Agent context additionally requires AGENT_USE and explicit local
scope. No domain agent is implicitly granted engineering access. Typed
EngineeringAgentTools implements existing AgentTool; name engineering.developer.context.v1.
A developer client must call it before changing code; no autonomous edit/execution or
provider registration is added. Domain agents continue using their existing approved
knowledge tool contracts. No engineering draft is inserted into approved knowledge.

Pages <=100, offset <=400000, impact depth <=4, visits <=200, 2 concurrent guarded
requests and 8 admissions/second per process. Read traversal checks a two-second
cooperative deadline; sorting/diff allocations can exceed it before the next check.
No raw query, arbitrary IDScope or filesystem paths. Audit logs use pseudonymous actor
hash, generated request ID, fixed operation/code, never input values. Framework-level
authentication/CSRF denials use existing security infrastructure; the local audit
guard records requests reaching it. No persistent user-level audit store was added.

## Operations

Existing Operations center tab "گراف مهندسی": live status, last success, job,
observed catalog counts, revision, snapshot, catalog hash, counts, changes, stale,
disabled or empty state. 30-second foreground polling, no retry loop, permission-based
manual refresh/retry, existing authenticated API client and CSRF. No mock values.
Micrometer meters:
- ukg.engineering.sync.duration (result)
- ukg.engineering.sync.outcome (result)
- ukg.engineering.sync.lock.contention
- ukg.engineering.sync.changes (kind)
- ukg.engineering.sync.backlog
- ukg.engineering.sync.last.success.epoch
- ukg.engineering.sync.freshness.seconds
- ukg.engineering.sync.retries

No main readiness change. Use existing Prometheus registry and Operations dashboard;
external Grafana scrape/alert verification is not included in offline acceptance.

## Acceptance and continuation

See AUTO-04-TEST-REPORT.md. Verify isolated Maven fixtures and offline frontend typecheck
on the target Windows installation. Real durable store/Redis/PG and authenticated
browser integration, full security/filter-chain integration, provider/workflow adoption,
plaintext search (requires reviewed safe manifest index), full historical API and
expert approval remain prerequisites where applicable. AUTO-05 must consume an
explicit snapshot/revision, distinguish stale/incomplete, and never infer approval.

## Completion addendum

See [AUTO-04-COMPLETION.md](AUTO-04-COMPLETION.md) for verified artifact launch,
manifest/persistence diagnostics, authenticated smoke and opt-in signed local engineering
approval. Global publication and domain agents remain unchanged and closed.
