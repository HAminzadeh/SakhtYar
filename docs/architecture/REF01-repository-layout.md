# Repository layout

Active application modules remain under `backend/` and `frontend/`. Local secrets, model cache and IDE state are not part of the versioned layout.

| Root | Versioned or proposed files |
|---|---:|
| `.claude/` | 26 |
| `.codegraph/` | 1 |
| `.github/` | 7 |
| `.run/` | 3 |
| `.sakhtyar/` | 1 |
| `archive/` | 97 |
| `artifacts/` | 3 |
| `backend/` | 898 |
| `deploy/` | 9 |
| `docs/` | 181 |
| `engineering/` | 418 |
| `examples/` | 1 |
| `frontend/` | 120 |
| `knowledge/` | 339 |
| `python/` | 48 |
| `quality-tests/` | 1 |
| `scripts/` | 65 |
| `tests/` | 70 |

The `archive/` directory is historical, not an alternative active build root. Runtime validation is separate.
