# Selected UKG-01 evidence

Run from source root only, with explicit --apply, if a new test is required. No rerun is needed for the recorded evidence.

- `python -B scripts/ukg/ukg01_live_graph.py --apply`
- `python -B scripts/ukg/ukg01_real_archive_restore.py --apply`

The archive runner intentionally targets the exact previously tested local archive and image. It is not a general production restore tool. The graph runner retains the original unused PostgreSQL function for provenance; its entry point runs only the graph test. Reports are written outside the repository. Never commit credentials, raw test output or database archives.
