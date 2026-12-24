# UKG-01 A-G Acceptance Runner

This package adds a read-only acceptance/preflight runner. It does NOT start Docker,
create/replace credentials, modify PostgreSQL, restore archives, or enable graph writes.

## Install
Extract the package at any location, then run `Install.py <repository-root>`.

## Run (Windows PowerShell 5.1)
```powershell
cd D:\ChatGPT_Projects\SakhtYar\source
$env:UKG01_NEO4J_IMAGE = 'neo4j:5.26.0-community@sha256:<approved-64-hex-digest>'
$env:UKG01_KNOWLEDGE_AUTH_FILE = 'D:\SakhtYar-Private\knowledge.auth'
$env:UKG01_KNOWLEDGE_TLS_DIR = 'D:\SakhtYar-Private\tls'
python -B scripts\ukg\ukg01_acceptance.py --root .
```
Optional archive catalog check:
```powershell
python -B scripts\ukg\ukg01_acceptance.py --root . --archive D:\Approved\backup.dump
```

The runner writes `docs/architecture/ukg-01/AUTO-ACCEPTANCE-REPORT.json`.
Exit code 0 means every check reported PASS. Exit code 2 means the phase remains
PARTIAL/NO_GO or has a manual review requirement.

## Important
- A missing Docker image is reported; the runner never pulls it.
- B reports `REVIEW_REQUIRED`; inspect `icacls` output and approve ACLs manually.
- C only runs `docker compose config --quiet`; it never runs `up`.
- D only probes an already-running, correctly labelled container; it never starts one.
- E only runs `pg_restore --list`; it never restores.
- F distinguishes current fixed console messages from a structured persistent log.
- G runs the existing UKG unittest suite.
- A PASS here is not production acceptance. TLS CA/hostname verification, mount/network
  ownership, backup encryption/signature, restore, Java driver and operational approval
  remain independent gates.

Neo4j TLS configuration must follow the version-matched Neo4j Operations Manual:
https://neo4j.com/docs/operations-manual/current/security/ssl-framework/
