# شواهد موجود پیش از اجرای محلی PRE-05

Pinned HEAD: `c0708cdd5e949efaaf5192c30af0edab7985d55f` (branch `v2`).
Parent: `0eca5002a4a89cc3da9b74c2783deccad3e17430`.

## GitHub Actions — 7/7 successful

| Workflow | Run |
|---|---|
| CI | https://github.com/HAminzadeh/SakhtYar/actions/runs/48514282048 |
| Phase 3 Offline Source Contracts | https://github.com/HAminzadeh/SakhtYar/actions/runs/48514282441 |
| E2E Source Readiness and Safety Contracts | https://github.com/HAminzadeh/SakhtYar/actions/runs/48514282008 |
| Phase 08 safety contracts | https://github.com/HAminzadeh/SakhtYar/actions/runs/48514282111 |
| Phase 2 offline scenario contracts | https://github.com/HAminzadeh/SakhtYar/actions/runs/48514282307 |
| Phase 09 Development Production Safety | https://github.com/HAminzadeh/SakhtYar/actions/runs/48514282042 |
| Phase 06 offline contracts/release evidence | https://github.com/HAminzadeh/SakhtYar/actions/runs/48514282298 |

## CI run detail

The CI run has four successful jobs:
- `backend`: `mvn clean verify`; targeted AI regression verifier; sanitized evidence artifact.
- `frontend`: locked `npm ci`; TypeScript/Vite build.
- `golden-and-compose`: golden evaluation, quality scenario catalog, compose syntax, migration naming, DB lifecycle safety contracts.
- `flyway-staging-smoke`: PostgreSQL 17 disposable container; all 75 Flyway migrations applied and migration history verified; synthetic finance/route revision contracts.

The Phase 3 source-contract run also passes the 24-plan inventory check explicitly described as source-only and BLOCKED, plus a synthetic browser harness without application server or credentials.

## What this evidence does not prove

- No 24 Business E2E completion.
- No production database migration or write.
- No live app startup/shutdown or Spring filter-chain integration proof.
- No actual local/remote model invocation or cloud-egress proof.
- No Prometheus/OpenTelemetry production scrape/export proof.
- No 40-phase/16-AI roadmap alignment.

This file records GitHub evidence already observed at the pinned base HEAD. PRE-05's own TestCandidate and ApplySource have not yet been executed on the user's Windows machine.
