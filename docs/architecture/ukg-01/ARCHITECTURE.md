# UKG-01 — Database boundaries, candidate 01

Base: v2 / 5b2e0feeb3e1e67ef4fd15207639c5a9836688be (2026-12-21).
UKG-00 is committed, not fully accepted: the latest CI frontend, Flyway staging and golden/compose passed; backend CI failed on Maven Central HTTP 429 resolving langchain4j:1.24.1. The earlier Windows Maven reactor succeeded (40 projects, 1283 tests); this does not prove a candidate build or current physical isolation.

## Existing evidence
- docker-compose.yml: db built from deploy/postgres (PostgreSQL 17, pgvector), data internal network; app services use existing runtime/migration credentials and MinIO. Existing local compose links external volumes; never use it for disposable tests.
- application.yml: datasource and Flyway credentials have separate references with legacy fallback; production real grants and principal separation must be verified, not assumed.
- V57 case ACL; V60 forced core scope guards; V61 egress guards; V46 workflow/queue; V74 budget reservation; V80 document review jobs; V81 latest known migration. No migration modification or new DB table in this package.
- scripts/database/runtime_privileges.reviewed.json: 240 declared objects, source grants only. inventory.json includes exact Git blob IDs and conservative per-object classifications, not live grants or ownership.
- Phase02SharedDatabaseAuditController already performs observation-only RLS inspection; T10DatasourceIdentityProbe is existing opt-in role evidence; neither proves physical separation.
- Existing workflow and review-job tables are domain-owned; there is no justification yet for a new worker metadata table in transactional DB. Worker artifact contract is independent and rejects REAL scope.

## Boundary design
| Actor | Source/target | Rights | Conditions |
|---|---|---|---|
| Product runtime | existing REAL PostgreSQL | domain read/write | existing case ACL, scoped role and RLS, unchanged |
| Test runner | standalone TEST PG and TEST graph (separate networks) | synthetic only | independently verified instance/database/principal and credentials; no REAL URL or network |
| Graph runtime | standalone KNOWLEDGE graph | admitted projection | disabled; Community edition lacks the required fine-grained role model, so service admission + edition review required before enabling |
| Development worker | future dedicated artifact namespace | owner-bound metadata | disabled; no REAL credentials/routes, TTL <= 7 days, digest and object key |
| DB observer | existing REAL PostgreSQL | static catalog observation only | explicit feature enablement and USER_MANAGE, ROLE_TESTER denied; no raw SQL, DDL, mutations, or business rows |

PostgreSQL and domain services remain authoritative; MinIO file storage and Git source remain authoritative. Neo4j is a separate rebuildable projection; Lucene and SQLite are future scoped derived/local stores, not activated.
The Python contract requires exact observed identity supplied by a trusted adapter, not caller assertions. It does NOT itself establish physical enforcement; do not wire callers to the contract before transport/identity attestation. Shared instance/network/secret reference rejected even if database names match. Existing logical TEST on shared DB is not declared physically isolated.

## Infrastructure
Standalone compose files never join existing data network, expose ports, use existing named volumes or attach product services. Knowledge graph has its own persistent volume; disposable test graph and PostgreSQL use tmpfs (no data retention). Test PostgreSQL is a minimal 17 smoke instance, not a Flyway-compatible clone unless separately supplied with reviewed postgis/pgvector build. Image variables require exact version + digest validated using ukg01.py images; verify publisher signatures, licenses and CVEs externally before start. Do not select unknown image hashes. TLS Bolt required; mount separately issued CA-trusted server certificate (public.crt, private.key) with restrictive file permissions, configure clients to verify hostname and CA. HTTP disabled. Auth file contains Neo4j initial credentials; never commit it. The healthchecks indicate socket/DB accepting connections only; correct authenticated readiness is a separate gate.
References: https://neo4j.com/docs/operations-manual/current/docker/security/ ; https://neo4j.com/docs/operations-manual/current/docker/docker-compose-standalone/ ; https://neo4j.com/docs/operations-manual/current/docker/dump-load/ .
Version and driver approval outstanding. No new dependency or Java Neo4j driver added; no graph runtime activated. Community single user graph database (neo4j plus system); no assumed Enterprise multi-database or RBAC.
ConfigRegistry and ConfigDoctorService observed at base, not modified: their existing runtime setting API has no graph connection; until credential rotation/pooling/retry/attestation are implemented, no graph client, automatic secret reveal, or network health call added.

## API
GET /api/v1/admin/quality/ukg-database-observation is absent unless app.ukg.database-observation.enabled=true. Reuses JdbcTemplate and existing security authority boundary; returns typed counts and restricted principal booleans. Static query timeout 3 seconds, one aggregate row, no pagination necessary for aggregates. No dynamic query or operation endpoint. No approval/audit mutation engine yet; explicitly gated. Existing audit/catalog endpoint unchanged. Connection pool acquisition timeout is existing Hikari configuration; overall bounded retry, credential rotation and admin audit not implemented. Test role forbidden even with USER_MANAGE. Failure messages redacted. Do not enable until endpoint security & runtime e2e verified.

## Deployment and acceptance
Install only writes candidate source files and runs offline checks. No Docker start, DB access, migration, configuration publication, secret handling, Git Commit/Push. Apply does not grant production use. Physical gate remains NO_GO.
