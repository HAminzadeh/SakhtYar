feat(ai): implement gateway-backed Persian Agent services and versioned contracts

Implement AI-03 across the existing Agent architecture without duplicating Agent classes or activating deferred AI capabilities.

### Agent Catalog and Contracts
- Add read-only versioned contract metadata for all ten registered Agents.
- Expose intent, capabilities, schema metadata, required permissions, timeout, owner module, execution mode, model policy and source/evidence policies.
- Preserve the existing AgentRegistry and AgentResult API contracts.
- Map the 18 requested business roles onto the existing 45-role catalog and owning domain modules.

### Persian Intelligence
- Replace the direct PersianAgent gateway invocation with a LangChain4j AiServices contract.
- Add a gateway-only ChatModel adapter; every model invocation continues through AiGateway admission, routing, budgets, provider policy and interaction recording.
- Reject tools, model overrides, extra messages, multimodal inputs and response-format overrides.
- Keep deterministic Java preclassification and extraction authoritative.
- Preserve structured caller input priority and deterministic extraction precedence.
- Return NEEDS_INPUT for unclassified requests rather than guessing a default intent.

### Prompt and Structured Output
- Resolve and verify the active production prompt version and content hash.
- Add a mandatory code-owned guardrail suffix and record stored/effective prompt hashes.
- Validate JSON shape, top-level keys, parameter allowlists, primitive types, source evidence and numeric ranges.
- Prevent model output from inventing numeric values or overwriting explicit structured parameters.
- Restrict deterministic fallback to transient provider availability/timeout failures; do not hide security, cancellation, policy or schema errors.

### Evidence and Traceability
- Add field-level provenance records for structured user input, deterministic extraction and model proposals.
- Mark all extracted evidence UNVERIFIED until a domain service validates it.
- Record assumptions and explicitly label confidence as uncalibrated.

### Technical, Financial, Legal and Matching Boundaries
- Reuse the existing construction, feasibility, financial, material, market, regulation, contract, legal and builder matching services.
- Keep all numeric calculations and legal decisions in deterministic domain services.
- Do not activate RAG, MCP, memory, remote providers or generic AiCapabilityPort capabilities.

### Tests and Verification
- Add contract catalog, Persian AiServices, schema, evidence, numeric-boundary, fallback and ambiguity tests.
- Retain the AgentRequest structured-input merge regression.
- Run the targeted Maven build and tests using the supplied PowerShell Verify mode before committing.
