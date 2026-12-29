# UKG-03 — Engineering graph, independent offline candidate

**Gate PARTIAL_NO_GO.** This is a working read-only increment, not a complete UKG-03 release. It does not expose a server API, publish a Neo4j snapshot or activate a feature in the application. No existing files, migration, production setting, or database are changed. Baseline: v2 / `5c1a4a6ef9bda5f499ff807cce26bbf1260cc421` (2026-12-29 08:13:26 Europe/Berlin). The UKG-02 commit reports operational GO; its physical acceptance was not independently repeated here.

## Run

Windows PowerShell 5.1 with the two delivered files together:
```powershell
powershell.exe -NoProfile -File ".\Install-UKG-03.ps1" -RepositoryPath "D:\ChatGPT_Projects\SakhtYar\source" -Apply
```
Omit -Apply for a dry run. Run -Rollback -ReceiptPath with the exact receipt printed by the successful installation. Rollback only removes the unchanged files recorded as additions. It refuses incompatible HEAD/branch and preserves altered files. No reset, pull, commit, push or database operation.

The ZIP is add-only, bound to the exact base SHA and per-file SHA-256. The script checks paths, archive bounds, hashes, local conflicts, tooling and repository identity. An installation folder outside source contains the receipt, per-run log and manifest. There is no preimage backup to make for absent files. A process kill in the narrow interval between file creation and journal replacement can leave an unjournaled addition; do not blindly remove such a file. Empty added directories and receipt/log remain after rollback. An already-applied identical payload is a no-op, not a re-run of acceptance. PowerShell itself was not executable in the delivery environment.

From the actual source root:
```powershell
python -u -B -m unittest discover -s tests/ukg -p test_ukg03_engineering_graph.py -v
python -u -B scripts/ukg/ukg03/engineering_graph.py --commit 5c1a4a6ef9bda5f499ff807cce26bbf1260cc421
```
Python >=3.11 and Java 21 with the source launcher and javac compiler module are required. The optional YAML adapter uses already available PyYAML; missing PyYAML is marked. Optional TS extraction uses the project's existing TypeScript 5.9.x and Node >=24, enabled with `--typescript`; do not install dependencies implicitly. The installer will attempt TypeScript only if already installed. No third-party dependency is added to the application or BOM. Maven, Docker, Spoon and JGraphT are not part of this offline increment.

## Contract and safety

- Git is authoritative: full commit, selected tracked regular blobs, SHA-1 integrity check against Git object IDs and SHA-256 source evidence. Working-tree changes are not parsed. File, aggregate, fact, traversal, memory and parser time limits are imposed. Outputs include no bodies, SQL values, configuration values, or raw diagnostics.
- The model is a deterministic `ukg03-engineering-draft/1` document with DEV/DRAFT status, `publicationAllowed=false`, canonical contentHash, source revision/path/hash/span, extractor/version/confidence and explicit unresolved facts. Java offsets are UTF-16 code unit offsets. Source paths and identifiers can still be sensitive engineering metadata; **never publish raw draft or share it publicly**. Export is optional to a new file under an owner-only POSIX directory outside the repository. Windows export is intentionally refused until ACL support is available. The console reports only aggregate counts.
- No repository Java or Python code executes during extraction. Java uses JDK parse-only compiler trees, no annotation processing/classpath analysis; TypeScript uses locally trusted installed compiler parse-only; no Maven plugins/build, runtime wiring, reflections, DB or CI execution. A parse failure yields an unknown status, not fabricated facts.
- UKG-02 GraphCore supports a deliberately small relation vocabulary and rejects self loops; its snapshot/ports are not a complete engineering graph contract. Do not silently coerce the engineering facts into business graph relations. This artifact is an offline extraction interchange candidate for UKG-06, not an additional database or canonical repository. A reviewed schema extension, physical Neo4j adapter, namespace authorization, actor/Case ACL, audit and atomic publish are required before runtime use.
- No real data, DB connection, production credentials, embedding, LLM or worker are used. Draft extraction is not an authorization boundary and is not exposed as a network service.
- API route candidates are lexical single-literal Spring annotations, not actual route registration; unresolved arrays/dynamic paths/security expressions are not guessed. SQL is limited to declared table/column/FK/index/rename syntax, and does not apply or reconstruct migrations. Maven evidence captures declared structures and local group/artifact matching; effective profile/BOM/managed resolution is not established.

## Matrix

| ID | Delivered | Missing for acceptance | Status |
|---|---|---|---|
| 03-01 | JDK21 syntax AST, generics/lambda and parse error fixture, source bounds | Spoon, real classpath, generated source policy beyond exclusions | PARTIAL |
| 03-02 | Type/member syntax IDs, overloads, inheritance claims, source hash | semantic FQN resolution, overrides/rename tracking | PARTIAL |
| 03-03 | call-site IDs/offsets and unresolved labels, imports and method references | static/virtual targets, reflection analysis, precision/recall, data/control flow | PARTIAL |
| 03-04 | declared Maven modules/dependencies/plugins/managed/profile entries, bounded SCC/impact | effective Maven model, BOM/CVE/license assessment, JGraphT implementation | PARTIAL |
| 03-05 | bean/injection/transaction candidates from annotations | qualifier values, conditional/profile/event and runtime verification | PARTIAL |
| 03-06 | PostgreSQL lexical DDL subset, table/column/FK candidates/index/rename, explicit unsupported | complete dialect, schema reconciliation, validated FK/entity/query mapping | PARTIAL |
| 03-07 | static annotation route candidates, normalized collision candidates | DTO validation/status/rule mapping, service chain and full stack | PARTIAL |
| 03-08 | TypeScript compiler adapter for declaration/import/JSX/call syntax | compiler fixture NOT RUN, API/route/query integration, type resolution/UI | PARTIAL / NOT RUN |
| 03-09 | JUnit annotation test declaration and CI file inventory | report provenance, JaCoCo, CI freshness, actual coverage mapping | PARTIAL |
| 03-10 | YAML declaration jobs/services/networks/env key names, dependencies, Python AST | profile/deployment/runtime roles and full config linkage | PARTIAL |
| 03-11 | ADR file candidates with approval unknown | rationale/status/supersedes/approval, links to commits and ADR conflict policy | PARTIAL |
| 03-12 | deterministic bounded reverse impact and SCC for declared Maven edges | JGraphT, path/confidence analytics, hotspots/SBOM, known precision/recall | PARTIAL |

All missing items remain unaccepted. Runtime feature stays absent; no claim of complete acceptance.
