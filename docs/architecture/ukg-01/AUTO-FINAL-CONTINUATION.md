# UKG-01-AUTO continuation — PARTIAL / NO_GO
Baseline v2 12f6c6a1bb7e2ef8d6cc2bd804a4579308dd29e0.
Adds digest-checked image archive caching and first-run random credentials.
Set UKG01_PRIVATE_DIR to an existing external private directory if no explicit
UKG01_KNOWLEDGE_AUTH_FILE is supplied. Windows ACL review remains mandatory.
Never replace existing credentials automatically. Existing TLS material and
approved image digest are still required. Docker save/load may not preserve
RepoDigests; offline restoration then fails closed. Cache is not a signed
artifact or protection against a malicious local administrator. Concurrent cache
writers are not supported. Existing container identity is checked before up;
full mount/network ownership verification is still pending.
Bootstrap remains disabled by default. No Java driver, TLS issuance/rotation,
backup restore or operational acceptance is claimed. No primary DB changes.
Seven focused offline tests passed; Docker and Maven not executed here.
