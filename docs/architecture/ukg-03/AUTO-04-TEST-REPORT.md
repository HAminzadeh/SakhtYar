# AUTO-04 test report

Base v2: 36e124a2d113bce9f17dd32145906a5917292313.

| Test | Result |
|---|---|
| JDK fallback fixture AUTO-02 | PASS, 5 groups |
| JDK fallback fixture AUTO-03 | PASS, 4 groups including 100k/100k scale |
| JDK fallback fixture AUTO-04 | PASS, 5 groups (page, impact, versions, scope/access, interruption/rate) |
| Python UKG-03 | 47 discovered, 45 passed, 2 skipped (optional TS dependency unavailable) |
| Python UKG-02 | 19 passed |
| Spring MVC + typed Agent fixture (Auto04WebTest) | NOT_RUN locally; included in Windows offline Maven gate |
| Real frontend typecheck | NOT_RUN locally; installer uses existing TypeScript only if present |
| Browser/UI and actual filter chain | NOT_RUN |
| Real Neo4j/Redis/PostgreSQL and Prometheus acceptance | NOT_RUN |
| Publication | BLOCKED, PARTIAL_NO_GO |

Installer preflight, apply, idempotency, exact index preservation and rollback simulations: PASS.
OpenAPI YAML parse: PASS.

Tools: OpenJDK 21.0.13.1, Python 3.12.16, Git 2.56.1.
JDK 21 compiler API via RunFixture.java; no Maven binary/real application dependencies
in this execution environment. No network downloads or service mutations. Python
tests ran in an offline fixture tree containing prior phase files and reviewed changes.
The static UI check verifies integration/state branches, not a rendered browser.
The Maven command selects only offline fixture tests; no service fixture classes.
No test process success is considered publication approval.
