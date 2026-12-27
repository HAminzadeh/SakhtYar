# UKG-02 independent domain increment
Base: v2 / 9c71dcc676c93ce3562f83ab6b4e3e3b328c934f (2026-12-24T18:08:46Z).
Source evidence: existing KnowledgeGraphBuilder and GraphRagIndexService use JdbcTemplate; GraphConnectivity is an optional TLS probe. UKG-01 remains PARTIAL_NO_GO. No runtime registration, API, database migration or production activation is included.

| Phase | Status | Evidence |
|---|---|---|
| 02-01 | PARTIAL | GraphCore typed records, bounded properties, namespace and reference validation; ports pending |
| 02-02 | PARTIAL | readable v1/v2, writable v2; registry and migration ledger pending |
| 02-03 | BLOCKED | operational adapter and disposable integration not delivered |
| 02-04 | PARTIAL | stable key, canonical hash, duplicate/orphan checks; concurrent writes and rename policy pending |
| 02-05 | BLOCKED | immutable domain records only; persistent promotion/rollback pending |
| 02-06 | PARTIAL | evidence and freshness validation; source lookup and stale propagation pending |
| 02-07 | PARTIAL | pure transition and revision-bound approval validation; authority/audit pending |
| 02-08 | BLOCKED | namespace isolation in identity only; real ACL admission pending |
| 02-09 | BLOCKED | legacy adapter and reconciliation pending |
| 02-10 | PARTIAL | deterministic validation receipt; persistent atomic publish pending |

Executed: Java 21 javac and standalone GraphCoreSmoke: 15 checks passed. Maven, Windows installer, integration, CI and regression not run. No dependency added. SourceRef is an opaque reference; callers must enforce classification and source authorization. The pure transition helper is not an authorization boundary. No full acceptance claim.

Run from repository root with JDK 21:
```
python -B scripts/ukg/ukg02_domain_test.py
```
