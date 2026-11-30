# SakhtYar AI Runtime — AI-01 completion candidate

Base: `426f53e2471b152e9d7d186a2855ba723abb1921` (`v2`). This is a **Maven-gated candidate**, not a production-ready certification. Prior 30 tests passed on the BCD candidate before this change. The installer must execute the new gate again.

## Dependency direction and contracts

`app -> agents -> ai-runtime -> LangChain4j (1.24.1 BOM)`; `ai-runtime` never depends on agents or business modules. No LangChain4j starter or auto-registration is introduced. Java 21 / Spring Boot 4.1.1 retained. Jackson 3 remains application JSON validation; LC4J has its own transitive dependencies. `ChatPort`, `ChatInput`, `ChatResult`, `ChatAdmission`, `ChatFailure` are framework-neutral. Streaming/embedding/reranking ports are contracts only, not activated implementations. Token counts are nullable in the runtime and mapped to 0 at the legacy DTO boundary.

## Local Ollama integration

`OllamaAiModelProvider` retains the existing bean, constructor and provider ID `ollama`. A single `OllamaRuntimeBridge` is injected by Spring. PersianAgent and AI Playground still use AiGateway/registry and the same DTOs. The configured transport is selected explicitly, without automatic transport retry/fallback. Changing the transport requires restart. Existing `OllamaProcessManager`, preload, CPU settings and ownership-based shutdown stay unchanged. The new transport checks configured model discovery at health time and before generation, accepts exact model name or untagged `:latest`, rejects explicit remote model metadata, maps settings, validates JSON and rejects unexpected tool requests. Legacy path is preserved for compatibility. Local adapter requires trusted non-TEST authentication, global enablement and operator no-cloud attestation. This is NOT proof of case/workspace isolation or daemon network isolation. Do not activate against real cases until case ACL, data scope and no-cloud verification have been independently demonstrated.

| Setting | Default | Meaning |
|---|---|---|
| `app.ai.ollama.transport` | `legacy` | `legacy` or `langchain4j` |
| `app.ai.ollama.daemon-no-cloud-attested` | `false` | Explicit operator assertion after checking daemon and firewall |
| existing `app.ai.enabled` | unchanged | global switch |
| existing `app.ai.ollama.base-url` | unchanged | new transport requires literal `http://127.0.0.1:<port>` |
| existing `app.ai.ollama.no-cloud` | unchanged | must be true for new transport |
| existing keep-alive | unchanged | new transport accepts -1, nonnegative seconds, or integral s/m/h durations; unsupported values fail closed |

In IntelliJ, for an isolated synthetic-only local session after confirming no-cloud, add VM options `-Dapp.ai.ollama.transport=langchain4j -Dapp.ai.ollama.daemon-no-cloud-attested=true`. Use the existing development setup and existing model settings; do not override data-isolation admission. To roll back transport, set `-Dapp.ai.ollama.transport=legacy` and restart. Do not blindly set attestation true: check the installed daemon was launched with `OLLAMA_NO_CLOUD=true`, is serving a local model, and network egress is blocked at OS/firewall level; existing externally managed daemons need independent verification. Loopback and model names alone cannot prove no-cloud. The bridge uses two health probes (Gateway plus direct-call protection); this is a conservative safety/latency trade-off. Background/system calls without authentication are rejected by the new path. The old path remains compatible, not newly certified.

## External adapters

`ExternalChatAdapter` implements reusable chat calls through LangChain4j. No Spring bean, route, default key, automatic probe or cloud activation is created. An explicit `ExternalModelSettings` with `enabled=true` and a genuine trusted `ExternalEgressAdmission` are both required; the product has no approved implementation of that policy in this candidate. Never bind settings or approval to an LLM/user DTO or supply a permissive policy. Read credentials from fixed environment references only after approval. A production approval implementation must bind an authorized case/principal, REAL data scope, request content/hash and version, destination/model, expiry and budget. Approval and external live requests are outside this package's verified scope. No secrets or REAL data belong in tests.

| Provider | Dialect | Approved base URL | Secret reference |
|---|---|---|---|
| OpenAI | Chat Completions | `https://api.openai.com/v1` | `SAKHTYAR_AI_OPENAI_API_KEY` |
| Anthropic | Native Messages | `https://api.anthropic.com/v1` | `SAKHTYAR_AI_ANTHROPIC_API_KEY` |
| Gemini | OpenAI compatibility | `https://generativelanguage.googleapis.com/v1beta/openai` | `SAKHTYAR_AI_GEMINI_API_KEY` |
| Azure OpenAI | Azure v1 Chat Completions | `https://<resource>.openai.azure.com/openai/v1` | `SAKHTYAR_AI_AZURE_OPENAI_API_KEY` |
| Mistral | Chat Completions compatible | `https://api.mistral.ai/v1` | `SAKHTYAR_AI_MISTRAL_API_KEY` |
| DeepSeek | Chat Completions compatible | `https://api.deepseek.com` | `SAKHTYAR_AI_DEEPSEEK_API_KEY` |
| vLLM | local OpenAI-compatible server | `http://127.0.0.1:<port>/v1` | `SAKHTYAR_AI_VLLM_API_KEY` |

Model IDs and Azure deployment names are supplied by trusted configuration, never guessed. Compatible does not mean every model supports every parameter. Text and locally validated JSON modes are implemented. No native structured-schema guarantee, streaming, tools, image processing, Azure Entra credentials or remote vLLM endpoints in external adapters at this stage. Live model capabilities, costs, retention, regional rules and provider-specific parameter parity remain UNVERIFIED. Existing DB-backed routing/model registry management is AI-02; do not insert external provider records as an activation mechanism.

## Transport and policy

The LC4J HTTP SPI is isolated in `PinnedChatHttpBuilder`; it uses Java 21 `PinnedHttpTransport`, which pins the exact URI, disables proxy/redirect, bounds request/response bodies to 2 MiB, checks admission before send/after receipt, imposes a deadline and attempts cancellation, and maps sanitized errors. It does not control DNS, system trust stores, OS firewall or a daemon's onward network; TLS validation and network controls remain necessary. No application automatic retries, no SSE on this transport. The existing Gateway conservatively does not retry/fallback typed runtime failures, pending route policy work. Do not confuse local authentication checks with proven case ACL. No database migration, frontend or deployment-profile modification.

## Verification

Run the installer from a clean tracked backend at the exact base SHA. It tests an isolated `git archive` snapshot, checks Surefire XML counts (97 selected test executions), resolves dependency tree, compiles app with runtime dependency, and only then backs up and installs. Maven may download dependencies. No app startup, no DB, no installed Ollama, no external API calls in the selected tests. `JdkTransportSmoke.java` (in distribution evidence) ran 20 independent Java 21 checks. Maven/Windows PowerShell execution of this new candidate, complete startup/build/E2E, live provider tests and case isolation have NOT been performed by the author. Keep backups outside repo; source rollback is not database rollback.

References: https://github.com/langchain4j/langchain4j/tree/1.24.1 ; https://docs.langchain4j.dev/integrations/language-models/ollama/ ; https://ai.google.dev/gemini-api/docs/openai ; https://learn.microsoft.com/en-us/azure/ai-foundry/openai/api-version-lifecycle ; https://docs.mistral.ai/api/endpoint/chat ; https://api-docs.deepseek.com/ ; https://docs.vllm.ai/en/latest/serving/openai_compatible_server.html .
