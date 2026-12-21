# UKG-00 | Architecture baseline and target (candidate 01)
Baseline: v2 / ff43f80a6fd52bfd3e69c169b49ef9b4df0dbbc3, commit UTC 2026-12-15 19:01:24.
Git tree: 498bf74150cdd55fed652ebdc537a8f0f6fcb50d. Evidence captured 2026-12-21.
All target decisions are proposed, disabled and subject to approval/acceptance; this phase does not install servers or dependencies.

## Observed architecture
* backend/pom.xml: Spring Boot 4.1.1, Java 21, LangChain4j BOM 1.24.1; 39 child reactor POMs (38 modules plus app); 132 declared direct internal edges, cycle-free. See declared-inventory.json. This is a declared, not effective Maven graph; profiles, transitive external dependencies, exclusions and CVEs not established.
* frontend/package.json: React 19.3, TypeScript ~5.9, Vite 8.3, Ant Design 6.6; Node >=24. Preserve RTL and typed existing API client.
* backend/app/src/main/java/com/sakhtyar/SakhtYarApplication.java: composition root registers profile safety, infrastructure and migration initializers. Do not start it during this baseline audit.
* engineering/context-engine/pom.xml and engineering/launcher-ui/pom.xml: separate engineering tools; no product agent role or production persistence authority.
* 81 migration blobs V1 through V81 under backend/app/src/main/resources/db/migration; no migration is edited.
* Existing docs/architecture/AI03-PRE01-module-boundaries.md and AI03-PRE05-module-graph.json are historical, not authoritative for this commit. Current inventory is regenerated from all pinned reactor POMs.
* Source-level evidence: CaseController @RequestMapping /api/v1/cases -> CaseService.list -> CaseRepository.findVisibleRealCases (native query filters REAL and membership) -> construction_case in V2__phase0_schema.sql. CaseAccessService remains authorization authority. Runtime wiring not proven here.
* DocumentController /api/v1/cases/{caseId}/documents -> DocumentService.list -> requireCase -> DocumentRepository.findByCaseIdOrderByUploadedAtDesc -> case_document in V2. Upload checks identity and transaction before external I/O. MinIO remains object store.
* Ai14AutomationController /api/v1/intelligence/automation -> Ai14AutomationService (JdbcTemplate, WorkflowExecutor, AgentDataAdmission, actor-scoped history, advisory lock) -> intelligence_workflow_execution / intelligence_workflow_step (V46__phase516_service_backed_intelligence.sql). frontend/src/components/AutomationProductPanel.tsx is the existing UI. Six processes and asynchronous execution remain unaccepted; no new scheduler.
* AgentDataAdmission requires authenticated AGENT_USE/admin, denies ROLE_TESTER, calls CaseAccessService. This is source-level evidence, not complete security acceptance.
* Risk and urban-planning, feasibility module boundaries: candidate paths only; historical guide calls them skeletons. Real feasibility service at analysis/.../feasibility/application/FeasibilityService.java. Do not mark new capability as complete.
* declared-inventory.json includes 39 module candidate rows. Symbols/API/test paths are candidates only. The original 48-family register and individual 203 subphase IDs were not supplied in this prompt or as a pinned source identified in the audit. No fabricated IDs. phase-roadmap.json maps the 20 supplied phase IDs to proposed owners and validates the phase DAG. Full historical mapping remains BLOCKED.

## Target boundaries
```mermaid
flowchart TD
  U[Existing React UI / studios] --> B[web-bff / app controllers]
  B --> I[Identity + Case ACL + scope + audit]
  B --> D[Domain services / knowledge]
  B --> A[agents / intelligence orchestration]
  A --> G[Existing AiGateway + ai-runtime]
  A --> K[UKG ports in knowledge / agent-contracts]
  D --> P[(PostgreSQL authoritative)]
  D --> M[(MinIO file objects)]
  K --> N[(Neo4j independent projection)]
  K --> L[(Lucene rebuildable index)]
  K --> J[Jena ontology / JGraphT in-process analysis]
  CE[Engineering Context Engine + SQLite] --> Git[Git source]
  CE --> K
  W[Governed Worker boundary - inactive] --> CE
  DEL[Delivery boundary - inactive] --> W
  A --> W
```
Arrows show intended calls/dependencies, not a deployed topology. UI never reads storage directly. Runtime Worker/Delivery arrows represent contracts only; no code execution or Git writes until later gates. PostgreSQL domain facts and MinIO objects remain authoritative; Neo4j versioned projection carries source IDs, commit/object version, scope/ACL, evidence and projection watermark. Lucene is disposable, rebuild from authorized graph or domain source; graph/index stale or missing must fail closed for publication. Context SQLite stays per-workspace engineering metadata, not domain truth. No business content in public Git.
Future Port contracts: versioned SourceRef, ProjectionEvent, AuthorizedQuery, EvidenceRef, WorkerRequest/Receipt, DeliveryProposal. All carry schema version, stable opaque ID, tenant/case/scope, actor from server security context, source revision/checksum, timestamps, bounded budgets and correlation ID. ACL enforced again at retrieval and effect boundary. Events at-least-once with idempotent source revision keys, retry bounds, dead-letter review; no exactly-once claim. Changes to live state require separate approval.
Windows: launcher remains operator UI, isolated source staging + PS5.1 installer, no elevation/automatic Git writes. Runtime profiles distinct; graph services in independent stores only after approved ADR and test topology. No service is launched by this package.

## Acceptance and confidence
SOURCE_REVIEWED: exact blob read and static path sampled. PATH_ONLY: existence in pinned tree only. TEST_EXECUTED: named test with result and environment. CI evidence at same HEAD is historical baseline, not candidate result.
Security phase 18 is transversal: deny default; REAL and TEST isolation; stable ACL, explicit purpose and classification, evidence/confidence and human publication approval; redact logs; untrusted text is data; scope quotas and timeouts; no cross-tenant graph expansion.
