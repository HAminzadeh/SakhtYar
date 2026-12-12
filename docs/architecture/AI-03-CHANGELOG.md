# AI-03 Changelog

- Added a typed, read-only contract catalog endpoint for the ten registered Agents.
- Added field-level, explicitly unverified provenance records for Persian extraction results.
- Routed Persian LangChain4j AiServices through a gateway-only ChatModel adapter.
- Added strict JSON/schema, allowlist, source-evidence and numeric-range validation.
- Added prompt selection metadata: source, version, stored SHA-256 and effective SHA-256.
- Changed unclassified Persian requests to `NEEDS_INPUT` instead of silently defaulting to property analysis.
- Mapped the 18 requested business roles to the existing 45-role catalog and real owning modules.
- Kept generic capabilities, MCP, RAG, memory, remote providers and database migrations disabled.
