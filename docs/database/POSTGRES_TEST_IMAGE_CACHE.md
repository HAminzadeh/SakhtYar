# Local startup — PostgreSQL 17 disposable test image

Baseline: v2 / 819a9d21676d2dd07bdfcbf741ae999864d13f2f.

The local Spring `LocalInfrastructureInitializer` checks Docker, then provisions the fixed official `postgres:17` image used by the phase-3 AI history disposable SQL tests. This is separate from the existing Compose database (`deploy/postgres/Dockerfile`, PostGIS/pgvector). No container is started by the cache, no volume is created/deleted, no database migrations or runtime grants are changed. Existing Compose known-good manifest and MinIO policy remain unchanged.

The same Java implementation can run outside Spring using JDK 21 source-file mode via `scripts/database/Ensure-SakhtYar-PostgresTestImage.ps1`. It is also called by the source installer after local deterministic tests. It checks daemon and image platform, uses an existing verified local archive first, pulls the official Docker Hub tag only when both archive and image are absent, or saves an already-present local image. It publishes immutable SHA-256-named TAR and a manifest atomically, uses a file lock, verifies archive size/hash and restored image ID. An existing image with conflicting identity, corrupt archive or incompatible platform is not silently replaced or fetched again. The first download uses the mutable major-version tag; subsequent runs use the recorded local image ID. An existing local image is a local trust-on-first-use baseline. SHA-256 integrity is not an authenticity signature; for offline transfer use a trusted source and verify the manifest/archive out-of-band. Intentional upgrades require operator review of the cache and tag, not automatic replacement. Interrupted saves may leave unreferenced archives; never delete active archives automatically.

Default local-only startup settings (no IDE change required):

* `app.local-infrastructure.postgres-test-image.enabled=true`
* `app.local-infrastructure.postgres-test-image.allow-pull=true`

Set `APP_LOCAL_INFRASTRUCTURE_POSTGRES_TEST_IMAGE_ALLOW_PULL=false` for an offline-only environment, or `APP_LOCAL_INFRASTRUCTURE_POSTGRES_TEST_IMAGE_ENABLED=false` to opt out. The added step is not run for server/production/development/test profiles even if combined with local. If test-image acquisition fails, local business startup can continue with a clear warning; test readiness is not asserted. The direct helper/installer instead reports nonzero on acquisition failure. Core service and reviewed migration/role gates remain unchanged.

Archive: `<repository-root>/.local/docker-images/postgres17-test/manifest.properties` and `postgres17-<sha256>.tar`. The existing `.gitignore` ignores `.local/`; this is intentional (large binary; no secrets or database backups in this image cache). Transfer just this directory to a new clone with the same Docker platform to recover offline. A normal Git clone alone does not include TAR files. No whole `.local` transfer: it may contain private credentials. A fresh install still needs the existing approved core-service setup and volumes.

After provisioning, run the existing Phase3 Verify installer if its HEAD preconditions still hold. Its ZIP is not changed. The unrelated Phase2 `postgres:17-alpine` tag and other Compose images retain their own lifecycle; this patch only provisions `postgres:17`. No Business E2E, V78 migration, or full application startup is certified by the cache tests.

Tests: deterministic fake Docker harness checks pull/save, cache hit, offline load, mismatched tag, platform, failed restore, corrupted archive, local reuse, offline absence, daemon failure, partial save and invalid manifest. Maven JUnit wrapper runs the same harness. Real Docker smoke test is the helper executed on the operator's machine. No registry or Docker daemon available in authoring environment.
