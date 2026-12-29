# UKG-03 candidate verification

Base v2: `5c1a4a6ef9bda5f499ff807cce26bbf1260cc421`.
Delivery environment: Python 3.12.16; Java runtime 21.0.13.1 with compiler module/source launcher; Node 24.24.0; Linux; no PowerShell, Maven or Docker. Project TypeScript compiler not installed. PyYAML available. No database or production service was accessed.

| Check | Result | Evidence |
|---|---|---|
| New fixture suite | 10 PASS, 1 SKIP | 11 tests; TypeScript adapter skipped: project compiler unavailable |
| Combined UKG offline Python regression | 112 PASS, 1 SKIP | 113 tests via PYTHONPATH=scripts/ukg; initial run without PYTHONPATH failed existing UKG01 import, corrected |
| UKG-02 focused regression | 19 PASS | existing test_ukg02*.py discovery |
| Node syntax validation | PASS | node --check typescript-syntax.cjs; not a TS compiler run |
| Java helper | PASS | Java source launch + fixture and pinned source scan |
| Real pinned source scan | PASS for extraction execution only | 1,359 selected files; 85,217 facts; 13,972 edges; 434 route candidates; zero declared dependency SCC cycles |
| AST/source syntax | 1,023 Java no-classpath, 102 Python syntax-only | Python UTF-8 BOM handling corrected; no false completeness |
| Maven | 40 POMs declared-only | parent + module/app POMs, not effective Maven |
| SQL | 81 migration files DDL subset-only | 56 files with unsupported statements reported, no migration execution |
| YAML | 16 declaration-only | optional YAML adapter used; no runtime configuration verification |
| ADR | 6 approval-unverified | no asserted approval |
| TypeScript | 91 source files inventoried; NOT RUN | no project TypeScript compiler in environment |
| Maven reactor / dependency tree / JGraphT / Spoon | NOT RUN | dependencies and tools not available, no new dependency approved |
| PowerShell installer and rollback | NOT RUN | Windows PowerShell 5.1 absent; static implementation only |
| ACL, Neo4j persistence, API/UI full-stack, JaCoCo, physical security | BLOCKED/NOT RUN | no operational publication in candidate |
| Git remote writes | NOT PERFORMED | work in isolated shallow clone; no commit/push |

Commands:
```bash
PYTHONPATH=scripts/ukg python -B -m unittest discover -s tests/ukg -p 'test_ukg*.py'
python -B scripts/ukg/ukg03/engineering_graph.py --commit 5c1a4a6ef9bda5f499ff807cce26bbf1260cc421
node --check scripts/ukg/ukg03/typescript-syntax.cjs
```

This is not a full reactor build, physical acceptance, or a full-graph coverage measurement. Source graph facts are candidate extraction records, not validated semantic knowledge. Final gate: **PARTIAL_NO_GO**.
