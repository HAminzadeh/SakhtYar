# AI-03 Implementation Matrix

- Base branch: `v2`
- Base commit: `b36f5bc43499ddcaa4187d3d4b3753111db6a88d`
- Scope: AI-03-A through AI-03-H
- Rule: reuse the ten registered Agents and deterministic domain services; do not add duplicate Agent classes or AgentType values.

## A — Agent catalog and role mapping

The existing `ai03-pre01-role-catalog.json` remains the authoritative 45-role catalog. This phase adds `requestedRoleMappings` for the 18 requested business roles and maps them to existing catalog roles, owning modules, execution modes and readiness states. No new AgentType is created.

## B — Agent contracts and registry

- Adds a read-only `GET /api/v1/agents/registry/contracts` endpoint.
- Exposes version, intent set, capabilities, XML schema metadata, required permissions, timeout, owning module, model policy, source/evidence policy, assumptions policy, missing-field policy and confidence calibration status.
- The existing `/registry` response and `AgentResult` constructors remain unchanged.
- XML descriptors remain metadata; XML transport is not activated by this change.

## C — Persian intelligence

- Replaces the direct `PersianAgent -> AiGateway` invocation with a LangChain4j `AiServices` contract backed by a `ChatModel` adapter that delegates only to `AiGateway`.
- The adapter rejects tool specifications, model overrides, response-format overrides, extra messages and multimodal content.
- Deterministic Java preclassification and extraction remain authoritative. AI intent may refine only the generic property-analysis candidate.
- Structured request parameters are filtered and remain higher priority than model output.
- Unclassified input returns `NEEDS_INPUT`; the Agent no longer silently assumes `PROPERTY_ANALYSIS`.
- Transient provider unavailability/timeouts may use deterministic fallback. Security, cancellation, policy and schema failures do not silently fall back.

## D — Prompt registry and structured output

- Resolves the exact production prompt version and stored SHA-256, with a reviewed classpath fallback at version `0`.
- Adds a mandatory code-owned safety suffix to every Persian prompt invocation and records both stored and effective prompt hashes.
- Strictly rejects malformed JSON, trailing tokens, unknown top-level fields, unknown parameter keys, wrong JSON types, impossible ranges and numeric/string/boolean values without source evidence.
- Model output does not overwrite explicit structured parameters or deterministic Java extraction.
- No raw prompt or raw provider exception is added to logs.

## E — Technical and financial Agents

Reuses `ConstructionAgent`, `FinancialAgent`, `FeasibilitySummaryTool`, `FinancialSummaryTool`, `FeasibilityService`, scenario cost snapshots and `MaterialPricePolicy`. Numeric engineering and financial calculations remain in Java domain services. Material and cost roles are mapped to their owning modules; no LLM calculation is introduced.

## F — Legal and matching Agents

Reuses `MunicipalityAgent`, `LegalAgent`, `ContractAgent`, `MatchingAgent`, regulation evidence and builder matching services. AI does not issue legal opinions, approve contracts, publish legal knowledge or execute matching side effects.

## G — shared AI service boundary

`GatewayChatModel` is a reusable policy-aware adapter. The active AiServices implementation in this phase is Persian extraction only. Generic classification/summarization/report-explanation task APIs are deferred until their shared prompt contracts, typed schemas and permission owners are defined; no placeholder API is added. Generic `AiCapabilityPort`, MCP tools, RAG/vector retrieval, memory and remote providers remain disabled; no direct provider access is introduced.

## H — tests and readiness

Added tests cover typed contracts, policy-aware AiServices routing, prompt version/hash propagation, untrusted JSON payload framing, schema rejection, numeric evidence, impossible percentages, deterministic fallback, security/cancellation boundaries, ambiguity and evidence metadata. Existing request merge regression remains in the targeted test set.

## Requested-role ownership summary

| Requested role | Owning module | Mode | State | Boundary |
|---|---|---|---|---|
| Document | document | HYBRID | PARTIAL_REUSE | Storage/ACL exists; AI extraction remains review-only |
| Knowledge Retrieval | knowledge | HYBRID | PARTIAL_REUSE | No RAG/vector activation |
| Regulation Compliance | regulation | DETERMINISTIC | REUSED | Rule/evidence services; no AI legal verdict |
| Material | material | DETERMINISTIC | REUSED | MaterialService/MaterialPricePolicy own values |
| Market | market-intelligence | DETERMINISTIC | REUSED | Sourced observations/comparables |
| Risk | risk | DETERMINISTIC | DEFERRED | No production application service at this HEAD |
| Scenario | scenario | DETERMINISTIC | REUSED | ScenarioService owns calculations |
| Negotiation | contract | HYBRID | DEFERRED | Proposal only; human approval required |
| Planning | automation | DETERMINISTIC | PARTIAL_REUSE | Workflow/schedule foundations only |
| Report | analysis | HYBRID | DEFERRED | No unified report publishing Agent |
| Knowledge Extraction/Verification | knowledge | HYBRID | PARTIAL_REUSE | AI import remains review-only |
| Due Diligence | casefile | HYBRID | DEFERRED | Cross-domain workflow not implemented |
| Quality Reviewer | quality | DETERMINISTIC | PARTIAL_REUSE | QA/E2E controls are not a product Agent |
| Supervisor | intelligence | DETERMINISTIC | PARTIAL_REUSE | WorkflowExecutor remains deterministic |
| User/Admin Copilot | agents | HYBRID | DEFERRED | No effectful tool surface |
| Data Quality | quality | DETERMINISTIC | PARTIAL_REUSE | Lineage/hash foundations only |
| Cost Estimation | analysis | DETERMINISTIC | REUSED | Feasibility/scenario/material services own calculations |
| Opportunity Matching | builder | DETERMINISTIC | REUSED | Reuses MatchingAgent/BuilderMatchingService |

## Explicitly not activated

- Generic AI capability registry and `AiCapabilityPort`
- MCP tools and external side effects
- RAG/vector retrieval and knowledge publication
- Conversation memory
- Remote/cloud model providers
- New AgentType values or duplicate Agent classes
- Database migrations or REAL database writes

## Verification status

Source changes are packaged against the exact Base SHA above. Maven compilation and JUnit tests have not been executed in this hosted environment because the local repository and Windows build environment are not mounted here. The included PowerShell `Verify` mode runs the targeted Maven compile/test sequence on the user's source tree and reports actual exit codes.
