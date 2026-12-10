# PRE04 compatibility status and carry-forward

| Boundary | Status | Acceptance still required |
|---|---|---|
| Existing Chat REST JSON | unchanged shape; controller opens diagnostic scope | actual Spring HTTP serialization/security and UI smoke |
| AgentBus | same admission, invocation and result guards; telemetry wrapper | actual Maven/Spring/DB and 10-Agent domain parity |
| Property XML opt-in | existing strict projection unchanged | real Property service parity; all other typed adapters remain disabled |
| Capability Port | still disabled | full ACL/executor/bridge, modes, prompt registry and per-cap telemetry |
| Existing Gateway | same routing/budget/egress; scoped correlation + counters | full token provenance, complete reservation, operational timeout/egress |
| AuditService | existing table and transaction policy | restricted role persistence test and retention review |
| Inspector | additive admin read-only API, fixed synthetic fixture | real HTTP ACL integration, optional UI and operational scrape |
| Monitoring | reuse existing registry and app export infrastructure | live Prometheus/OpenTelemetry evidence, bounded export policy |
| Migrations | no new migration; V1-V75 unchanged | previous runtime DB acceptance and all 24 Business E2E |

No cloud, provider registration, model invocation, domain business code, configuration or database modification is introduced by this candidate. Targeted regression gate: 292 baseline + 35 new = 327 (PRE-K 322, PRE-L 327). Local JDK/API-double checks are separate from Maven/real Micrometer/DB tests. PRE05 entry requires actual successful Verify/Push, CI and explicit remaining acceptance ledger. Full 40/16 roadmap alignment remains UNVERIFIED.
