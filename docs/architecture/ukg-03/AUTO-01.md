# UKG-03 FINAL AUTO 01 — source evidence hardening
Base: `a9be9a792b03a789cbe895bb9804ed4ff5c2640c` (v2, verified remote).
This is a draft increment, not a publication or complete operational acceptance.

## Changes
- Java compiler attribution emits source types, signature types, fields, direct supertypes, generic supertype arguments, overrides, selected resolved framework annotations and virtual call candidates. The original D/C/R protocol remains consumable; unknown row kinds are rejected.
- Spring injection candidates from attributed stereotypes, type hierarchy, explicit injection or single explicit constructor. Selected annotation identifiers are filtered; no SQL text, policy expressions, credentials or runtime wiring claims. Bean factories, qualifiers, profiles and conditionals are evidence only, not evaluated. Proxies and reflection remain unresolved.
- Explicit schema/table/column mappings are matched against uniquely named DDL facts only. Composite key and inheritance annotations are evidence, not proof of mapping equivalence.
- Python AST import candidates across pinned files; no Python application execution. Existing TypeScript API/static semantic links remain intact.
- Maven failures produce safe reason codes, exit status, step and elapsed heartbeat. Effective dependency tree adds version divergence and coordinate cycle candidate counts; active profile report digest and generated Java count are recorded. Reactor ordering follows Maven, not a guessed order.
- Coverage includes branch counts, report digest and matching pre/post class-tree hashes. Existing aggregate method/line mapping is not per-test attribution.
- Validate missing/changed pinned files, HEAD/index/status and duplicate/orphan graph IDs. A blocked stage reverts its overlay contributions.
- Optional private `--engineering-manifest <new-file>` writes a versioned draft with hashed symbols, source evidence, extraction provenance, edge kinds/confidence and a content hash. No DB metadata collector or publisher is introduced.

## Acceptance and limitations
The previous fixture exit 1, postgres RuntimeError and integrity ValueError were observed but not reproduced on the actual Windows installation. New diagnostics do not assert root cause. Maven reactor, active profiles and real JaCoCo run are still NOT_RUN here. Generated source files are counted, not promoted as pinned source facts. Cross-module attribution relies on current pinned Maven artifacts; static target is never a runtime dispatch guarantee. Full route/security policy resolution, factory wiring, implicit ORM naming, migration equivalence and PostgreSQL runtime metadata are incomplete. Existing role safety checks remain unchanged. The manifest contains repo-relative source evidence, not raw symbols; it is a private draft contract, not a ready schema matching payload. Phase 2 must implement the internal DataSource collector in an independently verified read-only transaction and a reviewed mapping contract. No production service, role, DB mutation, build or downloads were executed by this package.

## Local validation
Python 3.12.16; JDK 21.0.13.1; Node v24.24.0. Tests: 37 UKG-03 discovered, 35 passed and 2 TypeScript adapters skipped (compiler unavailable); 19 UKG-02 passed. No Maven installed in the preparation environment. Windows acceptance and full Maven/TS/JaCoCo require an authorized isolated run. 
Gate: PARTIAL_NO_GO; publicationAllowed=false.

## Runtime contract
No Git/Maven/Python/Node on production startup. The future runtime consumes a validated build manifest and compares a transactionally consistent catalog fingerprint. New snapshot is draft until explicit independent review. Old approved version must remain intact on failure. No manual psql is needed for the planned collector.
