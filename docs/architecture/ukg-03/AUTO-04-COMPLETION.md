# UKG-03 FINAL AUTO-04 — runtime completion

Base v2: `1ed5547a7255cc47a498adfb72a89c1cf3fcaa35`.
This continuation does not rename AUTO-04 or add AUTO-05.

## 1. Manifest and automatic local synchronization

An ordinary IntelliJ compilation cannot provide trustworthy complete source evidence.
The verifier is not relaxed. The build tool runs all required source stages against
the clean committed revision, then packages the v2 manifest and matching build info
from a private pinned workspace. It verifies the executable JAR's manifest bytes,
header, build ID and revision. It never uses the IDE target as an evidence artifact.
No runtime Python, Maven, Git, npm or source compilation is introduced.

The running application uses the existing local scheduler after ApplicationReady,
the existing PostgreSQL DataSource for read-only catalog metadata, Redis lease and
Neo4j TLS bootstrap. Every scheduled sync compares immutable source evidence with
observed schema, persists a validated private draft using AUTO-03 CAS and refreshes
the existing AUTO-04 read model. Source edits mark the current snapshot stale until
a new committed build. No PostgreSQL role, schema, table, row or migration changes
are introduced by UKG. Existing application startup/migration behavior is unchanged.
There is no automatic commit of dirty local source. Source changes are detected, not
promoted to trustworthy compiled evidence without a new build.

Dashboard now distinguishes manifest rejection reasons, configured vs working Neo4j,
the verified revision, and process identity. Neo4j start requires explicit local
launcher opt-in; schema creation (only existing UKG private constraints/indexes) is
separately opted in. No fallback to a pretend in-memory durable store. The coordinator
uses fixed reason codes to distinguish lease, catalog, manifest, and Neo4j stages.

## 2. Run on Windows after reviewing, staging and committing the patch

Stop the current local application normally before launching a replacement. Do not
stop other services or use production databases. Use the existing local infrastructure
and existing authorized accounts, including the existing configured PostgreSQL role.
The Maven evidence run executes existing project tests; it must have an isolated
test environment, not the live DEV or production database. Use authorized dependency
download only if needed. The default is offline.

```powershell
$repo = "D:\ChatGPT_Projects\SakhtYar\source"
$python = "$env:LOCALAPPDATA\Programs\Python\Python311\python.exe"
$private = "$env:LOCALAPPDATA\SakhtYar-UKG03-Final"
$cache = Join-Path $private "maven-cache"
New-Item -ItemType Directory -Force -Path $private,$cache | Out-Null
& $python -u -B "$repo\scripts\ukg\ukg03\auto02\build_artifact.py" --repo $repo --private $private --maven-repo $cache --confirm-isolated-dev --launch --allow-neo4j-schema
if ($LASTEXITCODE -ne 0) { throw "UKG04_BUILD_OR_LAUNCH_BLOCKED" }
```

If Neo4j constraints/indexes already exist, omit `--allow-neo4j-schema`.
If the Maven cache/npm cache lacks dependencies, use the authorized build with
`--allow-downloads` only after confirming the isolated test environment.
Inspect the fixed-code source acceptance report if the build blocks. Never fabricate
a manifest or copy one from a different commit. The builder emits the absolute
artifact receipt path. To restart the same verified artifact without recompilation:
repeat the command with `--reuse-receipt $artifactReceipt` (the exact emitted path)
and omit the schema flag after successful initial setup. The clean HEAD, JAR hash,
build info, manifest and source report are revalidated before launch.

## 3. Operational evidence

From a separate PowerShell, after the app starts, run the authenticated read-only
smoke probe, using the actual local backend HTTP port (not the frontend/Neo4j port).
Use a local operator account with OPERATIONS_READ and AGENT_USE. The script prompts
locally for its existing access token without echoing or persisting it. Never paste
a token into a chat. Only loopback requests, no redirects/proxy, GET requests only.
It checks unauthenticated denial, verified manifest, active successful durable sync,
catalog facts, current fresh version, fact/evidence, impact, developer context and
a consistent final status. It does not claim full operational acceptance.

```powershell
$commit = (git -C $repo rev-parse HEAD).Trim()
$port = [int](Read-Host "Existing local backend port")
$first = Join-Path $private "smoke-before.json"
& $python -u -B "$repo\scripts\ukg\ukg03\auto04\accept_local.py" smoke --port $port --revision $commit --report $first
if ($LASTEXITCODE -ne 0) { throw "SMOKE_BLOCKED" }
```

Restart the exact artifact normally (reuse receipt); re-authenticate and collect a
second report at a new path. The stable revision/content/schema/snapshot and
different process IDs verify restart/readback at the API boundary. No destructive
tests are run against the user's live graph. Full operational review independently
requires isolated Neo4j rollback/failure and real Redis contention, PostgreSQL
read-only checks, runtime/DI/security mapping, migration/JPA equivalence, coverage
adequacy, authenticated browser/security and human expert approval. Existing
`AUTO-03.md` documents the disposable Neo4j fixture. Fixtures and smoke results
are not interchangeable.

## 4. Controlled publication — local engineering knowledge only

The existing public/business/legal graph, global publicationAllowed flag, public
GraphCore and domain agent contracts remain unchanged and closed. This patch adds
a separate explicitly approved local engineering read context, not a public
publisher or a promotion of candidate links to verified facts. The original
Neo4j draft and all confidence labels remain intact. Agent context can return
`ENGINEERING_APPROVED_LOCAL` with its local publication bit only when selected
by the existing authorized Agent client and the current snapshot is freshly
durable, manifest-verified and exactly matches an unexpired Ed25519 signature
under the operator's configured trusted public key. An older/stale/changed
snapshot, rejection, missing signature, wrong key or expiry fails closed.
No write-capable publication endpoint or domain-agent registration is introduced.
The dashboard reports `localPublicationAllowed` separately. The existing
`publicationAllowed=false` on dashboard remains global.

After two actual smoke reports, an expert creates a review JSON in a private
directory with schema `ukg03-auto04-expert-review/1`, `version` copied exactly
from the actual smoke report and a `checks` object for the following eight keys:
- isolatedNeo4jRollback
- redisContention
- postgresReadOnly
- runtimeDispatchAndSecurityReview
- migrationAndJpaReview
- coverageAdequacy
- browserAndAuthorization
- expertApproval

Every entry must contain `status: "PASS"`, a relative `evidenceFile` under that
private directory and its actual `evidenceSha256`. Do not make up evidence or
mark a blocked test PASS. The preparer verifies the actual files and their hashes;
expert judgment of contents is explicitly an operator responsibility.

```powershell
$second = Join-Path $private "smoke-after.json"
$review = Join-Path $private "expert-review.json"
$statement = Join-Path $private "approval-statement.tsv"
& $python -u -B "$repo\scripts\ukg\ukg03\auto04\accept_local.py" prepare-approval --first $first --second $second --review $review --statement $statement
if ($LASTEXITCODE -ne 0) { throw "APPROVAL_EVIDENCE_BLOCKED" }
```

Only the actual approving expert/authorized operator may sign. Select a private,
ACL-protected directory (not repository, not a shared folder) for the signing key.
Never provide the signing key to the application. Use JDK 21 source-file mode:

```powershell
$approvalTool = "$repo\backend\app\src\main\java\com\sakhtyar\ukg\auto\PublicationApproval.java"
$secret = Join-Path $private "approval-private.pkcs8"
$public = Join-Path $private "approval-public.x509"
$approval = Join-Path $private "approval.signed"
java $approvalTool keygen $secret $public
if ($LASTEXITCODE -ne 0) { throw "KEYGEN_BLOCKED" }
java $approvalTool sign $secret $statement $approval --confirm-reviewed-local-only
if ($LASTEXITCODE -ne 0) { throw "SIGN_BLOCKED" }
```

Configure the next local run explicitly, reusing the verified artifact after
stopping the old process normally. The signed statement expires after 24 hours;
changed snapshot/source or stale sync invalidates its local approval when observed.

```powershell
& $python -u -B "$repo\scripts\ukg\ukg03\auto02\build_artifact.py" --repo $repo --private $private --maven-repo $cache --confirm-isolated-dev --launch --reuse-receipt $artifactReceipt --approval $approval --approval-public-key $public
```

Check the actual Operations panel and agent context again. Remove the opt-in or
approval file to disable the local read eligibility. Global publication and
business/legal graph integration require a separately authorized publisher and
policy; this patch intentionally does not implement them.

## 5. Acceptance status

The installer runs selected offline Python and Maven tests and existing frontend
typecheck when available, does not stage/commit/push, and does not launch services.
The delivered patch cannot claim real Neo4j/Redis/PostgreSQL acceptance or a signed
expert-approved snapshot without the target environment evidence. All four status
fields reflect factual runtime results, not installer success.
