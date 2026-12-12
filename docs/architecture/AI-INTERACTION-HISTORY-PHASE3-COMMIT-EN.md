# Proposed commit message (after reviewing the actual local diff)

```text
feat(ai-history): add phase 3 metadata-only security foundation candidate

- Keep ai-interaction-history as the single evidence owner and preserve the
  existing agent contracts, authoritative message and usage ledgers, and
  append-oriented recorder transaction boundaries.
- Introduce operation-specific payload policy with fail-closed metadata-only
  recording; refuse redacted/full-content runtime configurations pending
  admission and lifecycle approval. Do not retain new message copies, tool
  arguments/results or feedback comments in the history payload columns.
- Add bounded Persian-aware redaction with Unicode digit normalization,
  nested JSON depth/node bounds, cycle detection and conservative masking.
- Add an isolated AES-GCM envelope primitive with trace/event/purpose/policy
  AAD, external versioned key resolution, tamper detection and rotation;
  leave production full-content persistence and key infrastructure disabled.
- Add V78 additive payload-policy, redaction-version and retention metadata
  for event, tool and feedback rows; preserve legacy rows unclassified and
  reject new legacy classifications or nonempty metadata-only payloads.
- Add candidate agent/time and outcome/time indexes and extend migration
  runtime requirements without granting additional privileges.
- Add bounded attempt-metric aggregation and synthetic Java/SQL tests; keep
  the actual ai_usage_event token ledger authoritative and do not estimate cost.
- Deliver pinned-source Audit/Apply/Verify installer with checksum validation,
  target protection, backups, scoped Maven output, isolated optional SQL
  tests, and PRE/E2E sidecar evidence without upgrading historical acceptance.

Authoring evidence: standalone JDK 21 synthetic checks (26 passed), Python
installer unit checks (6 passed), pinned Recorder blob/27 exact edits verified.
Local Maven, PostgreSQL, PowerShell, CI, RLS/ACL and Business E2E results are
not claimed; update this paragraph only with actual local evidence.

Acceptance: partial candidate only. No production migration or final release.
```
