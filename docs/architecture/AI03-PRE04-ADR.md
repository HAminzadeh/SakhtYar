# ADR — AI-03-PRE-04: bounded AI observability and contract inspection

Status: partial source candidate. Baseline `f338e748209c7a3268ec70907b797ca1411b96c0`.

## Decision and scope

Reuse AuditService and AuditPayloadSanitizer, existing ai_usage_event, app Micrometer/Prometheus/OpenTelemetry infrastructure, AgentBus and the PRE01/02 ContractSchemas registry. No parallel monitoring system, table, transport, scheduler, Agent or provider. Add the Spring Boot-managed `io.micrometer:micrometer-core` compile dependency to agents; app already contains the Prometheus registry and actuator. Do not add a monitoring-to-agents or agents-to-monitoring dependency. Actual effective dependency tree and application startup must still be verified. No changes to the existing market MonitoringService or its schedules.

## Trace and event taxonomy

| Event | Existing destination | Metadata | Failure policy |
|---|---|---|---|
| `PERSIAN_INPUT_NORMALIZED` | AuditService / existing PERSIAN_INPUT_REQUEST aggregate ID | status, source INPUT_GATEWAY, schema version, bounded counts, typed agentCorrelationId | existing REQUIRED transaction; propagate failure, no new model retry |
| `AGENT_<TYPE>_<STATUS>` | AuditService / existing AGENT_EXECUTION request ID | status, source AGENT_BUS, scope REAL, duration, warning/missing counts, schema version, typed correlation/invocation/parent invocation UUIDs | existing best-effort Bus behavior; count failure, no repeat; transaction rollback behavior remains that of AuditService |
| `AI_ROUTE` | existing system logger and ai_usage_event | correlation/attempt, route kind, fallback, status/duration; usage row contains existing provider/model codes and token columns | existing usage persistence failure propagates; no new model retry |
| Agent denial / cancellation / invalid result | existing MeterRegistry only | fixed agent type and bounded outcome; no audit write under denied caller | preserve rejection/cancellation |

`AgentController.chat` creates an internal server UUID and closes the frame in try-with-resources. `PersianInputGateway` records this UUID in its sanitized input audit; execution context snapshots the root; nested AgentBus calls get unique invocation IDs and parent IDs. `AiGateway` uses the scoped UUID in its existing correlation_id field and retains independent attempt UUIDs. Standalone Gateway or input requests get new diagnostic IDs. A new execution from an active child agent does not inherit the child context. No caller-supplied HTTP header, XML value, case/actor string or MDC correlation is treated as an authority. Existing HTTP correlation filter and existing validated MDC traceId are not overwritten. ThreadLocal is synchronous/non-inheritable and is cleared/restored in finally. Request/run linkage uses existing request IDs; there is no new DB column. Internal Property XML correlation remains separate from the server-generated telemetry root. Capability execution remains disabled, so capability/prompt/approval and async distributed trace propagation are not asserted.

## Metric contract

| Metric | Type | Allowed tags |
|---|---|---|
| sakhtyar.agent.execution | timer with 9 explicit SLO thresholds (5ms,25ms,100ms,500ms,1s,5s,30s,120s,300s) | agent = ten AgentType values or UNKNOWN; outcome = SUCCESS/PARTIAL/NEEDS_INPUT/FAILED/REJECTED/CANCELLED/ERROR |
| sakhtyar.agent.errors | counter | same labels; FAILED/REJECTED/CANCELLED/ERROR |
| sakhtyar.agent.audit.failures | counter | agent only |
| sakhtyar.ai.route.attempt | timer, same SLOs | route = DEFAULT/PRIMARY/FALLBACK/CANARY/UNKNOWN; fallback = true/false; outcome = SUCCESS/FAILED/REJECTED/UNKNOWN |
| sakhtyar.ai.route.errors | counter | same route labels; non-success |
| sakhtyar.ai.usage.reporting | counter | direction = input/output; evidence = POSITIVE_REPORTED/NOT_PROVEN |

Bounded base meter identities (not Prometheus exported bucket series): 77 agent timer identities, at most 44 agent error identities, 11 audit failure identities, 40 route timer identities, at most 30 route error identities and 4 usage reporting identities. No dynamic model, provider, user, case, request, UUID, error text or payload in metric tags. Positive-reported is not authoritative token accounting; legacy zero or absent values mean NOT_PROVEN. V30 input_tokens/output_tokens are NOT NULL; existing DB zeros are not modified or represented as measured zero by the new counters. Existing nullable estimated_cost remains unchanged. Route metrics observe the existing recorded attempt trace, not all pre-admission rejections, non-eligible/health probes or persistence-failed attempts. No extra health call is made for metrics. No registry -> no-op; metric runtime exception -> fixed warning and no retry. Real Prometheus scrape, histogram export and production registry wiring not verified here.

## Read-only inspector

- `GET /api/v1/admin/ai/contracts`: registered namespace/root/version/direction/owner only, sorted; 40 reviewed definitions.
- `GET /api/v1/admin/ai/contracts/self-check`: fixed classpath synthetic PropertyRequest, byte-limited and validated with ContractSchemas; success code VALID_SYNTHETIC_FIXTURE. No caller-supplied XML, raw XML echo, persistence, provider, secret, health or routing call. Invalid local fixture returns fixed HTTP 503 reason. Explicit ROLE_ADMIN + AI_MANAGE, reject anonymous and ROLE_TESTER even with both roles. Existing security filter still applies to `/api/v1/admin/ai/**`. Actual HTTP filter-chain wiring and app startup require acceptance. Existing routing preview remains separate and unchanged.

## Compatibility and rollback

Existing public REST/JSON DTOs and endpoints remain unchanged in shape; new endpoints are additive. No frontend XML requirement, no new business formulas, no change to 10 Agent implementations or domain services, no migration after V75. Preserve PRE03's opt-in Property adapter; do not activate other incomplete XML/Capability routes or permit fallback on invalid canonical data. The PRE04 source gate compares all existing main Java/XSD inventory hashes, declared internal graph, and sensitive lexical references, and accepts only reviewed telemetry/inspector changes plus micrometer-core. This is not a bytecode/call-site proof or full business parity. Legacy adapter removal requires typed full mappings, runtime authorization, golden parity and explicit migration/rollback plan. Rollback uses Installer's exact hash-checked source backup before commit; no schema rollback needed for PRE04. The two old V74/V75 migration obligations remain separate.

References for technical API decisions: https://docs.micrometer.io/micrometer/reference/concepts/timers.html ; https://docs.micrometer.io/micrometer/reference/concepts/histogram-quantiles.html ; https://docs.spring.io/spring-framework/reference/core/beans/annotation-config/autowired.html . No unpinned version upgrades.
