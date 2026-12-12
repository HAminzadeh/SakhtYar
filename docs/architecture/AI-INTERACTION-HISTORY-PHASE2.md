# AI Interaction History — Phase 2

## Scope

This phase introduces an independent `ai-interaction-history` module. It captures the execution timeline around existing agent conversations and model calls without replacing the existing ledgers.

## Existing sources of truth retained

| Existing table | Responsibility retained |
|---|---|
| `agent_conversation` | Conversation identity and ownership |
| `agent_message` | Original user and assistant messages |
| `agent_run` | Completed workflow/run record |
| `ai_usage_event` | Provider usage, token counts, latency and usage evidence |
| `audit_event` | Security and business audit events |

The new module does not copy token counts, calculate cost, or replace the user-visible message store. It references `ai_usage_event` through `usage_event_id` and stores a redacted copy of conversation text only for timeline/search use.

## Module boundary

- `agent-contracts` owns the framework-free `AiInteractionRecorderPort`.
- `agents` depends on that contract and records agent execution, handoffs, model attempts and conversation messages through an optional port.
- `ai-interaction-history` implements the port using JDBC and PostgreSQL.
- `app` includes the new module in the Spring application runtime.
- The history module has no dependency on `agents`, `ai-runtime`, `casefile`, or provider SDKs.

## Tables

1. `ai_interaction_trace` — correlation root and references to existing request/conversation/case IDs.
2. `ai_interaction_event` — ordered event timeline, metadata and redacted message copy.
3. `ai_interaction_model_attempt` — provider/model/route/fallback outcome and fingerprint; usage remains in `ai_usage_event`.
4. `ai_interaction_agent_handoff` — parent/child agent edges, keyed by a unique per-invocation execution ID.
5. `ai_interaction_tool_call` — bounded redacted tool arguments and results.
6. `ai_interaction_feedback` — rating and redacted user comment.

All rows are append-oriented. Inserts use stable event keys or IDs with `ON CONFLICT DO NOTHING` to make repeated recorder calls idempotent. Runtime policy forbids UPDATE, DELETE and TRUNCATE.

## Privacy and security

- Raw prompts and model responses are not copied into the history tables.
- Conversation messages are redacted before their history copy is stored. The original `agent_message` behavior is unchanged.
- Common email, Iranian mobile, card-like number, national-ID-like number, bearer token and credential-assignment patterns are masked.
- Tool JSON is recursively bounded and sensitive keys such as password, token, secret and API key are replaced.
- Model prompt content is represented by a SHA-256 fingerprint, not by prompt text.
- Exception messages are not persisted; only stable error codes/types are recorded.
- The module exposes no public HTTP endpoint in this phase. Any future read API must enforce case ownership/ACL through the existing application admission boundary.

Redaction is defense-in-depth, not a guarantee of detecting every possible personal or secret value. Do not send unrestricted tool payloads to the recorder.

## Failure behavior

Recorder calls are isolated in their own transaction and are best-effort at call sites. Recorder failure is logged by exception type only and must not trigger an LLM retry, Agent retry, or user-message rollback. Existing AI execution and usage persistence remain authoritative.

## Migration and runtime privileges

- `V77__ai_interaction_history.sql` creates only the six new tables and indexes.
- It does not issue GRANT or ALTER ROLE statements.
- `scripts/database/migration_runtime_policy.json` adds V77's source-level minimum: SELECT/INSERT and explicit denial of UPDATE/DELETE/TRUNCATE.
- The existing `role_lifecycle.py DraftClone` workflow must generate a fresh runtime privilege draft on a disposable clone. A DBA/operator must review and commit that draft before `ApplyRole`.
- Never grant access to the new tables manually on Production as part of this patch.

## Retention

No automatic deletion job is enabled. Retention duration, legal hold, export and deletion semantics require an explicit product/legal policy and a separately privileged maintenance workflow. The application runtime role has no update/delete/truncate privileges.

## Validation

- Maven reactor tests cover redaction and recorder idempotency contracts.
- `tests/database/test_ai_interaction_history_phase2.py` checks the migration inventory and runtime-policy contract.
- `Invoke-SakhtYar-AIHistory-PostgresTest.ps1` applies V77 to a disposable PostgreSQL 17 container and executes SQL assertions.
