feat(local-startup): provision and persist PostgreSQL 17 disposable test image

- Extend the existing local infrastructure startup with an offline-first preflight for the phase-3 history test image.
- Reuse the project-local Docker cache root while isolating the new manifest from the legacy Compose image inventory.
- Restore missing images from a validated TAR; pull the fixed official registry tag only when no archive or image exists.
- Persist image identity, platform, size and SHA-256 using locked, atomic cache publication; reject corrupt or conflicting cached state.
- Add an equivalent PowerShell entry point using the same Java implementation and JDK 21 source-file execution.
- Add deterministic cache regression tests and Maven JUnit integration; document offline transfer and local-only controls.
- Preserve Compose database image, existing volumes, MinIO known-good policy, existing migrations and runtime ACL gates.

Validation: 12 deterministic fake-Docker scenarios passed with JDK 21 in authoring environment. Actual Docker provisioning and Maven integration require operator evidence. No final runtime/Business E2E acceptance asserted.
