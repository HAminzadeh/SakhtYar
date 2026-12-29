# UKG-03 — semantic and traceability continuation

**Status: PARTIAL_NO_GO.** Base `v2 / 5c1a4a6ef9bda5f499ff807cce26bbf1260cc421`. This is an add-only continuation of the nine-file UKG-03 v1.7 payload, not a production feature or completion declaration. Original payload bytes and existing Git index are preserved. No application POM, database, service, migration, or deployment is changed.

## Windows execution

Extract the continuation ZIP to a new directory outside the repository. Run its `install.py` with the known Python 3.11 executable, `--repo D:\ChatGPT_Projects\SakhtYar\source` first for dry run and repeat with `--apply` after reviewing the preflight. It checks Git origin, v2/HEAD, all nine original file hashes, the manifest and added file hashes, then adds only absent files and runs UKG-03 and UKG-02 fixture suites. It uses `os.link` for atomic add-only writes (NTFS or another hard-link-capable filesystem required). The Python process controls real child return codes. Existing staged files remain staged; new files are not staged. Do not manually clear the lock or receipt after interruption without reviewing it. A sudden process kill before receipt replacement can leave an unjournaled addition; preserve and inspect it. Empty directories may remain after rollback.

Run the extended local scan (compiler and Node must already be installed for `--typescript`):

```powershell
$repo = 'D:\ChatGPT_Projects\SakhtYar\source'
$python = 'C:\Users\s.mosavi\AppData\Local\Programs\Python\Python311\python.exe'
cd $repo
& $python -u -B scripts/ukg/ukg03/evidence_graph.py --typescript
```

The scan reads exact committed Git blobs, not staged or dirty files. The console reports counts only. Candidates carry source and target evidence in-memory; ambiguity and missing matches remain visible. Exact table identifiers are linked; no live schema reconciliation is claimed. API wrapper calls are lexical candidates (import and literal/template path shape), not a typechecker or runtime evidence; dynamic options, ambiguous routes and unimported wrappers are excluded. TypeScript compiler absent means NOT RUN. `--effective-pom <path>` and `--jacoco <path>` optionally parse externally produced reports (aggregate values and SHA-256); provenance remains EXTERNAL_UNVERIFIED, so an imported report alone cannot advance the gate.

## Spoon / JGraphT isolated prototype (requires local verification)

The independent `scripts/ukg/ukg03/semantic-tool` Maven POM pins Spoon 11.2.0 and JGraphT 1.5.2, with no change to the application's BOM. It includes a fixture for overloaded calls and recursion. No dependencies were installed or Maven commands run in the delivery environment. **Before running on actual source, run the fixture in a disposable copy** of this tool and review dependency provenance, licenses and allowed repository settings. Maven may download executable dependencies/plugins; use the project's approved Maven mirror/settings, or offline `-o` if fully cached. Do not run against production infrastructure.

Example for Windows PowerShell, with a new private work directory outside the repo:

```powershell
$repo = 'D:\ChatGPT_Projects\SakhtYar\source'
$python = 'C:\Users\s.mosavi\AppData\Local\Programs\Python\Python311\python.exe'
$java = 'C:\Program Files\Eclipse Adoptium\jdk-21.0.12.101-hotspot\bin\java.exe'
$maven = (Get-Command mvn.cmd -CommandType Application -ErrorAction Stop | Select-Object -First 1).Source
$work = Join-Path $env:LOCALAPPDATA ('SakhtYar-UKG03-' + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $work | Out-Null
Copy-Item -LiteralPath (Join-Path $repo 'scripts\ukg\ukg03\semantic-tool') -Destination (Join-Path $work 'semantic-tool') -Recurse
$tool = Join-Path $work 'semantic-tool'
$toolClasspath = Join-Path $work 'tool-classpath.txt'
& $maven -f (Join-Path $tool 'pom.xml') -s (Join-Path $repo 'config\ukg01\maven-central.xml') test org.apache.maven.plugins:maven-dependency-plugin:3.8.1:build-classpath "-Dmdep.outputFile=$toolClasspath"
if ($LASTEXITCODE -ne 0) { throw 'Semantic tool fixture/build failed; retain output for review' }
```

Only after fixture PASS, an operator may prepare a private source snapshot (Windows private directory ACL must be checked by the operator; no raw graph export):

```powershell
$source = Join-Path $work 'pinned-source'
& $python -u -B (Join-Path $repo 'scripts\ukg\ukg03\evidence_graph.py') --root $repo --prepare-semantic $source
if ($LASTEXITCODE -ne 0) { throw 'Pinned source preparation failed' }
```

This copies tracked `src/main/java` only. It does not generate any code or establish an effective application classpath. For a meaningful Spoon run, supply `app-classpath.txt` containing one **trusted absolute existing JAR/directory per line** from an independently verified build of the exact source revision and compatible profile. Module-specific resolution and generated sources are not yet accommodated; a flattened classpath can produce conflicts, so qualify the result accordingly. No auto-download of application artifacts and no runtime application class loading by the extractor. Do not treat the absence of a classpath as a success or use arbitrary JARs.

```powershell
$appClasspath = Join-Path $work 'app-classpath.txt'
if (!(Test-Path -LiteralPath $appClasspath -PathType Leaf)) { throw 'Verified app classpath required' }
$cp = (Join-Path $tool 'target\classes') + [IO.Path]::PathSeparator + (Get-Content -LiteralPath $toolClasspath -Raw).Trim()
& $java -Xmx2g -cp $cp ukg03.SemanticGraph $source $appClasspath
if ($LASTEXITCODE -ne 0) { throw 'Spoon analysis failed; acceptance remains blocked' }
```

Spoon calls are compile-time source declaration candidates, not proof of actual virtual dispatch. JGraphT deduplicates call edges and counts strongly connected components including self-calls. The prototype emits aggregate counts; integrating these rows into the canonical engineering graph requires a reviewed schema and stable semantic IDs. The semantic tool has not been compiled or run here.

## Twelve-subphase acceptance matrix

| Subphase | Evidence in this continuation | Remaining gate |
|---|---|---|
| 03-01 | Pinned main-Java preparation; isolated Spoon tool source/fixture | Maven fixture, real per-module classpath, generated sources |
| 03-02 | Exact FQN candidate edges; Spoon declarations (unverified) | Full semantic identity and override tracking |
| 03-03 | Spoon source call resolution prototype | Build/run, virtual targets, method references, control/data flow, precision/recall |
| 03-04 | Effective POM import with hash and unresolved-coordinate count | Real Maven reactor evidence, transitive graph, BOM, licenses/CVE |
| 03-05 | Existing Spring annotation candidates preserved | Effective bean wiring/qualifiers/conditions/runtime verification |
| 03-06 | DDL-reference and explicit JPA-table candidate links | Actual PostgreSQL schema, FK/column/query reconciliation |
| 03-07 | Structural API method/path shape matches with ambiguity rejection | DTO, business rules, actual route and security mapping |
| 03-08 | TS import and imported API wrapper candidate links | TS compiler execution locally, typecheck/router/query integration |
| 03-09 | JaCoCo aggregate import and hash | Fresh coverage and CI proof bound to commit, test-to-code mapping |
| 03-10 | Baseline YAML/CI/config candidates retained | Effective deployment/profile/roles evidence |
| 03-11 | Baseline ADR inventory retained | Owner approval and supersession evidence |
| 03-12 | JGraphT call graph/SCC prototype | Actual compile/run, broader impact, performance, precision and graph persistence review |

Never declare GO on the basis of installer success, external unsigned reports, or syntactic correlations. No commit/push, runtime wiring, network services, database writes or GraphCore contract changes are authorized by this increment.

## Verification in isolated Linux environment

- Original nine file hashes unchanged and original manifest SHA verified.
- UKG-03: 18 tests, 16 passed, 2 skipped because the project TS compiler was not installed (Java JPA fixture passed).
- UKG-02 regression: 19 passed.
- Python installer: 3 synthetic repository tests passed (dry run/apply with preexisting staged addition, test failure rollback, local conflict rejection). No real Windows execution here. No actual application deployment in these tests.
- Real pinned extraction: 1,359 files, 85,217 facts and 13,972 existing edges (TS disabled). New candidate links: 263 DDL-reference matches and 12 JPA-table matches, 14 ambiguous DDL matches and 12 unmatched DDL references. 60 extends and 144 implements claims unresolved by exact FQN matching; no guessed links. TS route candidates NOT RUN.
- Maven, Spoon/JGraphT compilation and fixture, effective Maven output, full TS compiler, JaCoCo live report, Docker, Spring, PostgreSQL, Neo4j and operational acceptance: NOT RUN in this environment.
