# UKG-01 completion increment

Reference: v2 / 463b598f6158ec966c4359082a29d2f046110a7c.
Preserves successful local Runtime NetworkFix, canonical databases, active volumes,
and feature flags. This increment is not a production deployment.

## Implemented
- Source policy alignment for the 240 reviewed objects; report historical inventory
  blob drift and objects still classified RESTRICTED_UNTIL_REVIEW. No grant changes.
- Isolated PostgreSQL 17 synthetic fixture on Docker network none, no host ports,
  fresh random credential, dedicated tmpfs, fixed fixture table and a restricted
  role. Check positive and negative RLS access, CRUD and privilege denial,
  logical archive round trip including RLS. Only verified disposable container
  resources are cleaned up. Operator supplies a previously approved local image ID.
- Local DEVELOPMENT task/artifact store using SQLite, owner/worker/correlation
  binding, immutable IDs, transactional writes, SHA-256, TTL and total size limits.
  Local trusted adapter only, no product API, no REAL input. Not a multi-user
  authorization service; caller authentication and actual content classification
  remain integration requirements. Application expiry is not secure disk erasure.
- Existing isolated synthetic Neo4j restart and dump/load test reused.
- Optional SHA-256 and safe raw graph tar inspection, optional explicit restore into
  a newly labeled offline graph volume and Neo4j offline consistency check.
  No original graph data volume mount, no live database startup, no password
  printing. Consistency check is not source equivalence, RPO or business recovery.
- Single report and separate SOURCE_GATE and SYNTHETIC_GATE; source tests run
  automatically in the new GitHub workflow. Existing release gates unchanged.

## Usage (Windows, repository root)
    python -B scripts/ukg/ukg01_completion.py

The following command requires operator approval for locally cached image ID and
temporary containers. The existing PostgreSQL product container is never queried.
    python -B scripts/ukg/ukg01_completion.py --apply --postgres-image sha256:<approved-local-image-id>

Optional graph archive check/clone: only use a verified private archive and trusted
hash from its original backup journal. Add arguments to the preceding command:
    --graph-archive <absolute-private-graph-data.tar> --archive-sha256 <trusted-sha256> --restore-graph-archive

The synthetic fixtures and clone can require several minutes and disk space.
A blocked cleanup preserves unknown resources for manual review.
On failure retain the report; do not run broad Docker cleanup or alter existing
volume/ACL settings to force acceptance.

## Remaining operational acceptance
- Actual effective REAL PostgreSQL owners, grants, RLS policy, role membership and
  approval of classification. Inventory alignment is not authorization.
- Worker integration with authenticated principal, physical network restrictions,
  trusted classification and retention/encryption controls.
- Full real source backup/restore equivalence with original ACLs/roles,
  independently managed encryption and measured RPO/RTO.
- Product-wide Maven/frontend/physical E2E and release CI results.
- All existing feature and approval gates remain disabled/fail closed.

CI on reference HEAD: CI, Phase3 offline, Phase2–13 offline passed; Phase08,
Phase09, Phase06 and E2E source readiness failed. Missing legacy Java source
paths were reported by Phase08/09/06; these prior-phase contracts are not
disabled or rewritten by this increment. Their restoration requires a separate
source review, rather than inventing replacement security implementations.

## PostgreSQL restricted-operation follow-up

Reference: v2 / da5c20a680c79be2e3495bfc0545bfeb0502125b.
The operator's prior execution confirmed 79 offline tests, source alignment,
synthetic Neo4j restart/restore and offline consistency of the 82-file graph
archive clone. The PostgreSQL fixture blocked on an unexpected restricted-operation
error; the original report did not identify the statement or actual SQLSTATE.

Negative probes now enforce SQLSTATE 42501 inside a PL/pgSQL subtransaction under
the restricted effective role, with a distinct marker for each operation. Any
unexpected success rolls back the prohibited change; other errors are not accepted
as proof. Diagnostics contain the case name, SQLSTATE if available and exit code,
not raw SQL or secrets. Positive CRUD, cross-tenant read/update/delete, effective
role and negative operations are checked; the restored database repeats the role
and negative checks. These are synthetic SET ROLE tests, not actual REAL login,
database ACL restoration, or a full production policy audit.

To rerun only the previously blocked synthetic PostgreSQL fixture (no graph
startup or restore), use the same explicitly approved local PostgreSQL image ID:

    python -B scripts/ukg/ukg01_completion.py --apply --postgres-only --postgres-image sha256:<approved-local-image-id>

A successful targeted run reports POSTGRES_GATE=GO and SYNTHETIC_GATE=PARTIAL;
the previously successful graph evidence is not asserted as a newly executed test.
Overall phase remains PARTIAL_NO_GO until mandatory operational approvals.

### PostgreSQL readiness follow-up

Reference: v2 / 9784c84d6dfffc64e7bd20faa9ffa1f089099527.
Operator execution blocked at readiness with psql exit 2 and unavailable SQLSTATE.
The previous probe could connect to the temporary Unix-socket initialization
server before final startup. This is a plausible race, not a confirmed root cause.
The test harness now uses explicit TCP loopback inside the network-none container
for psql, pg_dump and pg_restore, passes the generated fixture password only
through the container environment, validates PostgreSQL 17 and connection
identity, and waits for three consecutive checks of the same postmaster.
Transient connection failures reset readiness; unexpected identity or persistent
failure blocks the gate with a fixed diagnostic category. No host port, production
database or runtime graph changes. Physical readiness remains operator-verified.
