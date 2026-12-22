# UKG-01-AUTO candidate — PARTIAL / NO_GO
Base: v2 1cf91d929192956d62c0a009828aaa5a69feaae2.
Local bootstrap uses existing standalone knowledge compose; PostgreSQL unchanged.
Requires independently approved Neo4j tag@digest, external private auth file
(neo4j/password), and external TLS directory with private.key and public.crt.
Set UKG01_NEO4J_IMAGE, UKG01_KNOWLEDGE_AUTH_FILE, UKG01_KNOWLEDGE_TLS_DIR
in the IntelliJ run environment. Do not commit credentials. Existing image is
reused; otherwise pull is attempted. No automatic recreation or deletion.
Opt in via app.ukg.local-bootstrap.enabled=true only after reviewing Docker resource ownership. Graph runtime remains disabled.
The authenticated cypher-shell probe is not independent CA/hostname validation.
Archive catalog inspection: python -B scripts/ukg/local_graph_bootstrap.py --root . --archive <absolute dump path>
No restore or SQL execution in archive inspection. Restore requires a separate
approved destination. Do not restore into the primary database for testing.
Outstanding: automated private credential/TLS provisioning and rotation, verified
certificate trust, offline archive cache, driver integration, graph backup/restore,
resource ownership preflight, operational tests, full startup report and production
acceptance. Do not treat this candidate as full UKG-01-AUTO-FINAL acceptance.
