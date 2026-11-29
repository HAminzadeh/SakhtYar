# SakhtYar — Modular monolith (v2)

SakhtYar supports construction-partnership workflows. The Java 21 / Spring Boot backend is a Maven modular monolith; the frontend uses React, TypeScript, Vite and Persian RTL. The backend module list in `backend/pom.xml` is authoritative. No business module is merged or removed by the structural refactoring.

## Repository map

- `backend/`: application, independent business modules, Flyway migrations.
- `frontend/`: active web application; locked dependencies are in `frontend/package-lock.json`.
- `python/`: Python processing utilities.
- `knowledge/raw-documents/`: original knowledge corpus; see knowledge manifests.
- `knowledge/extracted-packages/`: extracted knowledge packages; consult `knowledge/manifests/` when present.
- `engineering/`: engineering harness and tooling; the Claude launcher entry point remains `Run-Claude-Free.cmd` at the root.
- `docs/`, `scripts/`, `tests/`, `deploy/`: project documentation, operational tools, verification and deployment.
- `archive/`, `artifacts/` (when present): historical reference materials and retained evidence, not proof of current runtime acceptance.

The historical identity-v1 release manifest is not a current source manifest. When present, `archive/legacy-documents/readMe/PATHS.json` maps the archived documentation paths.

## Development and verification

Read [AGENTS.md](AGENTS.md), the module POMs, the frontend package manifest and [CI workflow](.github/workflows/ci.yml) before running commands. Use Java 21 and Node as declared in `frontend/package.json`. Install dependencies only in an approved development environment. Run `npm run build` in `frontend/` after a locked install. Backend CI uses Maven `clean verify` in `backend/`; execute integration tests only against isolated disposable test infrastructure. Do not use real data or production credentials for testing.

Do not edit previously applied Flyway migrations, weaken authorization/RLS, or publish unreviewed knowledge. Keep local secrets outside Git. See the REF-01 delivery report for structure checks and pending runtime acceptance; a file move is not a runtime test.
