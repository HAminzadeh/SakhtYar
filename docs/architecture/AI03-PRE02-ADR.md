# AI-03-PRE-02 — Secure XML and inactive capability contracts

Baseline: `45ca2f3fef7c35cb49568af6ad7c76e59e76619c` (v2).

## Decision and alternatives
- Reuse the PRE-01 `ContractSchemas` closed grammar and semantic checks. Add a bounded StAX pre-scan and immutable structural tree; retain bounded DOM XSD validation. This is not a streaming-only engine, and it does not claim complete legacy DTO parity. Serialize deterministically; reject a round trip if the structure or header changes. Prefixes and comments are not represented in structural DTOs; raw bytes and C14N hashes retain distinct purposes.
- Use Java 21 XMLDSig `TransformService` C14N 1.1 without comments on already-validated bounded XML, not an ad-hoc whitespace transformation. Raw SHA-256 and canonical SHA-256 are separate; neither is a signature, authorization, semantic equality nor proof of evidence.
- Add 12 roots to the existing capability/v1 schema with version 1.0 (additive new message identities, no change to 28 previous root definitions). Older clients reject unknown roots; no implicit downgrade. The PRE-01 inventory is historical. New inventory is 40 roots. No unrestricted wildcard.
- For numeric extraction, accept only a deliberately narrow JSON subset (flat three numeric fields, plain decimal; no exponent, escaped keys, duplicate, nested, trailing or unknown fields). This is not a general JSON parser and is not the active Gateway JSON format. All model-derived values are candidates only; require independent supplied facts and explicit evidence stamps, mark projected facts UNVERIFIED, and emit NEEDS_INPUT on conflict. No second Persian normalizer. Preserve existing Normalizer, Canonicalizer, InputGateway and Glossary/KnowledgeResolver; active PersianAgent still calls AiGateway directly.
- Keep existing `AiCapabilityPort` and `DisabledCapabilityPort`. Add metadata-only eight descriptors, four mode names (only DETERMINISTIC_ONLY declared for fixtures), local bounded attempt guard and exact synthetic test fixtures. The 60-catalog is descriptive, not executable. No production authorization or registration. No new dependency, bean, DB migration, Provider, route, prompt system, REST API or business formula. Test-only executor is not a replacement for Phase06FakeAiModelProvider; actual bridge reuse remains open.
- Do not wire `AiGateway`: trusted principal/case/workspace admission, actual source references, remaining deadline/attempt propagation (including fallback), authoritative pricing/reservation and egress evidence remain open. No unrestricted prompt, secret or full case data enters a new model path. Hard in-flight cancel remains unproven. Existing budget deny, global disable, local restrictions and Canary disable remain unchanged.
- No result cache; request-local exact structural serialization hash prevents repeated identical represented invocation under one explicit binding. Not a complete semantic dedup, distributed lease, monetary budget, tokenizer, or authority. Future wiring must use server-issued, verified context, configuration revisions and recheck ACL.

## Rollback
Source-only change; previous installer backup and Verify/Rollback preserve later modifications. No database rollback is involved. No production activation is authorized.

## References
- Oracle Java 21 XMLInputFactory: https://docs.oracle.com/en/java/javase/21/docs/api/java.xml/javax/xml/stream/XMLInputFactory.html
- Oracle Java 21 standard algorithm names: https://docs.oracle.com/en/java/javase/21/docs/specs/security/standard-names.html
- W3C C14N 1.1: https://www.w3.org/TR/xml-c14n11/
