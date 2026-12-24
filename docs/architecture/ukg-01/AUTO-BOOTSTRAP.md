# UKG-01 one-command local bootstrap

## Required project approval
Set the exact project-approved Neo4j image digest in
`config/ukg01/approved-images.json`. The placeholder is deliberately rejected.
Do not use `latest` or an unverified digest.

## Run (Windows PowerShell 5.1)
```powershell
cd D:\ChatGPT_Projects\SakhtYar\source
python -B -m unittest discover -s tests/ukg -v
python -B scripts/ukg/ukg01_auto.py --root .
```

First run creates private material under `%ProgramData%\SakhtYar\UKG-01\private`
unless `UKG01_PRIVATE_DIR` is set. It applies a current-user Windows ACL, creates
a random auth file without replacing existing credentials, and generates a
self-signed local Bolt certificate using OpenSSL only when neither TLS file exists.
Existing partial TLS material is never overwritten.

It then calls the existing local graph bootstrap. That bootstrap may start only
the isolated knowledge-graph Compose project after its checks. PostgreSQL is not
modified and no archive is restored.

## Acceptance limitations
The self-signed certificate is for local Bolt encryption only; it is not a CA
trust chain and does not prove external CA/hostname trust. The existing
cypher-shell probe must be checked against the selected Neo4j version's TLS
trust behavior before claiming full D acceptance. The image digest must be
approved by the project; the package does not silently trust a registry digest.
Java driver integration, independent TLS trust validation, full mount/network
ownership verification, and real backup restore remain separate acceptance gates.
