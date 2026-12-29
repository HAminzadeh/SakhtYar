# UKG-02 operational acceptance (items 7–12)

Reviewed baseline: `15630801a74baccda923b82326d3e65dfc359265`, branch `v2`.

Run from the actual repository, using the supplied PowerShell installer or:
```powershell
python -u -B scripts/ukg/ukg02_operational_acceptance.py --root . --report .local/ukg02-operational.json
```

Prerequisites: local Docker Desktop (desktop-linux or default context), approved pinned image or image pull access, Git, Python 3.11+, JDK 17+ with javac, Maven, and OpenSSL (Git for Windows OpenSSL is supported). Stop the IntelliJ application run before Maven clean; do not stop or delete the normal graph or volume. Allow disk space for the fixture image cache and Maven build. Do not set Docker host/context or Compose override environment variables.

| Item | Required evidence |
|---|---|
| 7 Fresh provisioning | unique project pair, empty slot, new ACL-protected auth/TLS, actual graph/proxy, authenticated query, isolated synthetic record |
| 8 Recovery | repeated healthy reconciliation without restart; stopped graph/proxy recovery; real Docker unhealthy state and restart; identical container IDs, named volume, certificate and synthetic record |
| 9 TLS | positive Java read-only query via the shared production configuration; wrong trust rejects with TLS/certificate cause in actual Neo4j driver; wrong hostname rejected by Python and Java JSSE on the same live peer |
| 10 Concurrency | two independent Python processes; explicit LockBusy rejection across different private paths, no second material, owner completes provisioning |
| 11 Regression | complete UKG unittest discovery, full Maven clean/test, fresh Surefire evidence; optional live cases are skipped only in the normal reactor |
| 12 Automated security review | approved source Compose hashes, image digest, ACL, mounts, isolated networks, exact loopback exposure, absence of second secret creation, preserved material, scoped cleanup and production container identity check |

The fixture copies the approved Compose inputs into a private disposable Git root; the test adapter substitutes only project names, loopback port and the healthcheck fault gate in separate fixture Compose files. The approved originals remain byte-identical. The production proxy and graph reconciliation implementation are reused. The healthcheck marker is linked to PID 1's start tick, so it remains failed until the real Docker restart. Synthetic data is written only to the uniquely validated disposable graph. No production graph writes, no global Docker prune, no production Compose down, no commit/push.

The final security check is automated evidence, not an independent penetration test or certification. The isolated suite does not certify UKG-01 PostgreSQL/archive/synthetic gates. A gate is GO only when every required field is PASS in a fresh report and the process exits zero. Any failure remains NO_GO; reports and private diagnostic sandbox are retained on failure (cleanup is attempted only within proven fixture ownership). Do not share private sandbox contents; share only the acceptance JSON and relevant sanitized console errors. Never remove stale locks or foreign resources blindly.

The delivery environment can run the Python regression and static validations, not the Windows Docker/Maven acceptance. Do not mark the operational gate GO until the Windows report confirms it.
