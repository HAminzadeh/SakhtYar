# ADR — AI-03-PRE-05: Acceptance, Regression and Final Delivery

- Status: **PARTIAL / acceptance candidate**; this ADR does not declare AI-03 production-ready.
- Branch: `v2`
- Pinned source HEAD: `c0708cdd5e949efaaf5192c30af0edab7985d55f`
- Parent: `0eca5002a4a89cc3da9b74c2783deccad3e17430`
- Repository audit date: 2026-12-10
- Scope: PRE-M through PRE-N, activities PRE-094..PRE-110.

## Decision

PRE-05 is an acceptance and delivery layer. It does not create a second Gateway, AgentBus, workflow engine, schema registry, capability registry, database table, migration, provider, prompt service, runtime bean, frontend contract or business algorithm.

The package adds read-only source audit tooling, acceptance ledgers, a synthetic Persian regression dataset, XML/module inventories, developer guidance and a Windows PowerShell 5.1 installer. The installer tests the candidate in an isolated `git archive` snapshot and only applies the reviewed files to the original checkout after all mandatory source gates pass.

## Pinned HEAD findings

The current `v2` HEAD is `c0708cdd5e949efaaf5192c30af0edab7985d55f`, whose parent is the PRE-04 commit `0eca5002a4a89cc3da9b74c2783deccad3e17430`. The HEAD commit adds the 22 PRE-04 paths (9 modified and 13 new); the PRE-04 ADR and status document both describe remaining runtime acceptance.

The backend parent POM declares 38 child projects: 37 modules under `backend/modules` plus `app`. The POM-derived internal graph has 128 direct internal edges and no cycle in the reviewed graph. This is a declared-POM graph, not a substitute for Maven's effective dependency tree.

Current source inventory observed from the Git tree:
- 621 production Java files and 241 test Java files across backend modules and app.
- 10 existing Agent implementation classes.
- 6 checked-in XSD resources; `ContractSchemas` registers 40 unique QName/version/direction definitions and 40 synthetic fixture files are present.
- 75 sequential Flyway migrations, V1 through V75.
- 45 role catalog entries (10 existing Agent roles and 35 potential roles).
- 60 capability catalog entries (8 disabled fixture-only and 52 not implemented); no production runtime callers are declared.
- 24 E2E scenario plans: 23 `NOT_IMPLEMENTED_FULL_E2E`, one `LIMITED_CORE_FIXTURE` (E2E-14), zero `FULL_BUSINESS_E2E`.

## Existing CI evidence at the pinned HEAD

All seven GitHub Actions workflows attached to the pinned HEAD completed successfully:
- CI: https://github.com/HAminzadeh/SakhtYar/actions/runs/48514282048
- Phase 3 offline source contracts: https://github.com/HAminzadeh/SakhtYar/actions/runs/48514282441
- E2E source readiness and safety: https://github.com/HAminzadeh/SakhtYar/actions/runs/48514282008
- Phase 08 safety contracts: https://github.com/HAminzadeh/SakhtYar/actions/runs/48514282111
- Phase 2 offline scenario contracts: https://github.com/HAminzadeh/SakhtYar/actions/runs/48514282307
- Phase 09 development/production safety: https://github.com/HAminzadeh/SakhtYar/actions/runs/48514282042
- Phase 06 offline contracts/release evidence: https://github.com/HAminzadeh/SakhtYar/actions/runs/48514282298

The CI workflow's backend job ran `mvn clean verify` and the targeted AI regression evidence verifier successfully. The verifier declares 34 suites with a cumulative minimum of 327 tests and fails on failures, errors or skips. The same CI run completed the locked frontend `npm ci` + Vite build, golden/compose checks, and a disposable PostgreSQL 17 Flyway smoke applying all 75 source migrations. The database smoke was disposable CI infrastructure, not the user's REAL or shared database.

The Phase 3 source-contract workflow explicitly passed the check that the 24 scenario inventory remains honest and BLOCKED. The synthetic browser workflow was a viewport/RTL harness without an application server or credentials; it is not application UI/business-flow acceptance.

## Acceptance boundaries and unresolved work

1. **Runtime/security**: no complete application startup and shutdown against a disposable app database, no live Spring Security filter-chain proof for the new inspector endpoints, no end-to-end case ACL/RLS proof, and no physical network-egress/firewall attestation are claimed.
2. **AI boundary**: existing `PersianAgent`/`AiGateway` legacy path remains. Lexical scans and declared Maven dependencies are not bytecode reachability, runtime interception or a network firewall. No new capability is enabled.
3. **XML**: 40 registry definitions and fixtures exist; structural XSD validation is not semantic authorization. The full W3C canonicalization vector corpus and all domain-specific typed adapters are not claimed.
4. **Capabilities**: eight capabilities remain fixture-only and disabled; 52 catalog entries remain not implemented. Production ACL, prompt registry, budget reservation, trusted bridge and egress admission are blockers.
5. **Business E2E**: 24 plans are cataloged but not executed as 24 business scenarios. E2E-14 is limited core fixture only.
6. **Roadmap**: the checked-in master roadmap contains Phase 0..8 headings. No authoritative 40-phase roadmap or 16-AI roadmap was found in the repository tree; alignment is `UNVERIFIED`.
7. **PRE-01/PRE-04 traceability**: PRE-02 and PRE-03 have ID-specific ledgers in the repository. PRE-01 and PRE-04 do not have a complete per-ID ledger in the current Git tree; the PRE-05 110-row ledger marks unsupported mappings `UNVERIFIED` rather than reconstructing unknown titles or results.

## Operational constraints

- No database connection or migration is initiated by the audit script or installer.
- No LLM, local model, cloud provider, external API or secret is accessed by the audit.
- No production source code, Java runtime class, POM, frontend file or SQL migration is changed by this package; only new acceptance/documentation/tooling files are added.
- `TestCandidate` runs the full configured source gates on a `git archive` snapshot. `ApplySource` requires a fresh successful `TestCandidate` record for the same base SHA and ZIP hash.
- Backup is outside the repository. Rollback removes only files created by this package and only if their installed hashes are unchanged.
- No `git reset`, `git clean`, database reset, automatic commit or push.

## References

- Oracle Java 21 JAXP security guide: https://docs.oracle.com/en/java/javase/21/security/java-api-xml-processing-jaxp-security-guide.html
- W3C XML Schema 1.0: https://www.w3.org/TR/xmlschema-1/
- W3C Canonical XML 1.1: https://www.w3.org/TR/xml-c14n11/
- Spring Security authentication architecture: https://docs.spring.io/spring-security/reference/7.0/servlet/authentication/architecture.html
- Micrometer timers: https://docs.micrometer.io/micrometer/reference/concepts/timers.html
