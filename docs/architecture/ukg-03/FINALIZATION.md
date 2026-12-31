# UKG-03-FINAL — one integrated completion phase

Base: `v2 / af9b1adec2f8047c4040f78ddb9bac7e293f3981`. Add-only; no existing application file, POM, migration, service, Git index or production graph is modified. Installation is not acceptance. Reports are counts/hashes, not raw graph exports. The baseline is the explicitly selected commit, not the dirty working tree. The new tools are run from the installed worktree; commit the reviewed tooling separately if desired. Tool hashes are included in the report. Windows owner-only ACL: operator must use an existing private local directory; no raw graph output is produced.

## Seven workstreams

| Workstream | Implemented | Acceptance evidence / limits |
|---|---|---|
| Semantic integration | `complete.py` builds a revision-bound extension of the Engineering Graph fact/edge model. Source anchors validate pinned paths, SHA-256, line ranges, offsets. Existing structural/JPA candidates are retained; Spoon source declarations/calls and compiler-attributed Java call targets, TS references, Maven dependency graph, coverage and PostgreSQL matches are joined. Stage failure rolls back partial overlay mutations. | Summary/hash is deterministic for the same rows; no GraphCore storage/publishing changes. Edges are still compile-time or candidate, never runtime proof. No persisted graph export in this iteration. |
| Java modules | Pinned build workspace, Maven reactor `install -DskipTests`, separate per-module `dependency:build-classpath`, cache/workspace containment, classpath hashes. Spoon bridge emits rows; Java 21 JavacTask with `-proc:none` resolves overloaded methods, constructors and method references across unique declarations in the selected modules. | No flattening; errors and missing target classes fail closed. Generated classes available through compiled outputs; generated source declarations not pinned, hence not promoted. Runtime dispatch, reflection, Spring wiring and control/data-flow are not demonstrated. Calls outside method bodies (e.g. fields) and overlapping generics/anonymous classes require further precision review. |
| Maven effective | Per-module `help:effective-pom`, dependency plugin `tree -DoutputType=json`, compile classpath; effective model and transitive resolved coordinate edges, SHA-256 report hashes. Dedicated cache, central-only settings, offline by default. | Must use approved artifact cache/downloads. Profile selection is default reactor profile, not every deployment profile. License/CVE and artifact provenance review not automatic. |
| TS semantic | `npm ci --ignore-scripts` over pinned lockfile; both real TS configs; compiler program diagnostic gate; source declarations, resolved calls/imports/identifier symbols and checker-resolved API wrapper route candidates. | External package declarations are not mapped as source; dynamic routing/runtime, test-to-code and type-level precision beyond the extracted relationships require checks. TS config/app source coverage validated. |
| JaCoCo | Fresh local Maven test/JaCoCo run, Surefire counts, line instruction/branch evidence linked to unique compiler method ranges; report hashes. | Run only in isolated DEV environment with no production credentials/services. No arbitrary coverage threshold defined and no per-test attribution. Generated/external source remains unmapped. |
| PostgreSQL | Explicit loopback connection with limited preexisting read-only role, read-only repeatable-read transaction, 15s statement timeout, catalog-only SELECT, rollback. Matches table/column/FK DDL subset to current chosen schema. | No password collection or DDL/DML, no migrations. Historical DDL/renames, JPA mappings, types, constraint semantics and actual migration history require independent reconciliation. Exact-name matches are not schema equivalence. |
| Acceptance | Per-stage PASS/BLOCKED/NOT_RUN with proof hashes, pinned source verification, Git index/worktree checks, counts only. | Technical evidence collected is NOT a publication authorization. Always `publicationAllowed=false` until independent human review and a reviewed publication mechanism. |

## Local workflow (Windows PowerShell 5.1)

1. Save ZIP, verify its published SHA-256, extract to a fresh directory, dry-run then apply installer. Installer adds only byte-matching absent paths and runs UKG-03 and UKG-02 offline fixture suites; it never stages or commits. An interrupted install can leave an addition; re-run dry run to check it, do not delete conflicts. NTFS hard links are required. No arbitrary execution-policy changes.
2. Use a disposable DEV machine/VM where Maven build plugins and tests cannot reach production or private credentials. A temp folder alone is **not** a security sandbox. Java 21, Maven, Node 24, npm, Git, Python 3.11, psql must already be installed. Existing repo credentials are not copied intentionally; the pinned backend/frontend trees and central settings are copied only. Do not run with a production configuration. Set up a dedicated Maven repository/cache outside repo (an approved cache copy, or an empty directory with approved downloads). The npm cache must already contain the lockfile dependencies for offline execution. `--allow-downloads` is separate explicit permission and Maven uses the reviewed central-only settings; review npm lockfile origins before allowing downloads.
3. For real PostgreSQL, supply the existing local DEV database name, port, and limited read-only role (no superuser/CREATE/DML). Authentication is through preconfigured local libpq/pgpass; no password in script/arguments/report. The database and role must already be provisioned by an authorized administrator. Do not point at production or create a role/migrate from this tool. `--confirm-dev-database` asserts this operator has verified it. The script does not read or print passwords. The role may need catalog visibility; missing/empty schema blocks the gate.
4. Execute the runner below (all seven workstreams in one process). `--run-tests` explicitly allows execution of reviewed tests in isolated DEV. No production service start, Docker, deployment, commit/push or graph publishing. The private disposable build workspace is removed after completion; the aggregate report remains. A timeout/failure is reported as BLOCKED, never converted into PASS.

```powershell
$repo = 'D:\ChatGPT_Projects\SakhtYar\source'
$python = "$env:LOCALAPPDATA\Programs\Python\Python311\python.exe"
$commit = 'af9b1adec2f8047c4040f78ddb9bac7e293f3981'
$private = Join-Path $env:LOCALAPPDATA 'SakhtYar-UKG03-Final'
$cache = Join-Path $private 'maven-cache'
New-Item -ItemType Directory -Force -Path $private,$cache | Out-Null
# Verify directory ACL and isolated DEV environment before continuing.
$dbName = Read-Host 'Existing local DEV database name'
$dbUser = Read-Host 'Existing read-only DEV role'
$dbPort = [int](Read-Host 'Local DEV database port')
$report = Join-Path $private ('report-' + [guid]::NewGuid().ToString('N') + '.json')
& $python -u -B "$repo\scripts\ukg\ukg03\finalization\complete.py" `
    --repo $repo --commit $commit --work-parent $private --report $report `
    --maven-repo $cache --execute-build --run-tests --confirm-isolated-dev `
    --confirm-dev-database --db-name $dbName --db-user $dbUser --db-port $dbPort
$code = $LASTEXITCODE
Write-Host "RUN_EXIT=$code REPORT=$report"
if (Test-Path -LiteralPath $report) { Get-Content -LiteralPath $report -Raw }
```

If the dedicated Maven cache is empty or npm cache incomplete, the offline command intentionally blocks. Only after approving dependency downloads, rerun with a **new report filename** and append `--allow-downloads`. For safe preliminary scan omit build and DB confirmations; that is not full acceptance. The result exit code is 2 for missing/blocked execution evidence, 0 only for all evidence stages executed successfully (still review required), and nonzero for unexpected failure. No successful exit is authorization to publish. Do not share raw source/classpaths or credentials.

## Final acceptance policy

Review the report against the exact selected commit and tool hashes. Require all evidence stages, complete per-module classpath, zero compiler diagnostics, review ambiguous/unresolved identities, effective POM/profile and transitive artifacts, adequate test coverage as decided by owner, reconcile DB schema/migrations including historical name changes, verify runtime mappings and graph precision, and obtain signed/recorded human expert approval through the existing governance path. Technical reports do not certify legal/extracted knowledge. **Never change `publicationAllowed` to true merely to bypass a gate.** Graph publication requires a separately reviewed writer with graph revision/identity/rollback/authorization enforcement. No live graph write is included.

## Verification at delivery

The new Python fixtures cover integration identities, ambiguous duplicate targets, Spoon external targets, malformed responses/source anchors, effective Maven tree, JaCoCo source lines, catalog matches, rollback and fail-closed gate, plus actual Java 21 compiler attribution and failure fixtures. Node syntax check performed. Full application Maven/Spoon build, npm dependency installation/typecheck, JaCoCo real coverage and PostgreSQL live catalog were not run in the delivery environment because the required executables/dependencies/DEV database are unavailable. The report therefore cannot grant final GO. See test log packaged with delivery for exact counts.
