"""Generate a review-only proposal for future migrations, using the existing isolated clone.
Never installs a policy or grants privileges; caller must stop startup after this returns.
"""
from __future__ import annotations
import json
from pathlib import Path


def build_draft(previous, current, migrated, versions, minimums, missing, role_module):
    r = role_module
    before = {r.key(o): o for o in current if not o['extension']}
    after = {r.key(o): o for o in migrated if not o['extension']}
    draft = r.draft(migrated, versions)
    old = previous.get('objects', {})
    changed = sorted(k for k in before.keys() & after.keys() if before[k] != after[k])
    for k, rule in draft['objects'].items():
        prior = old.get(k)
        if k in before and k not in changed and isinstance(prior, dict):
            # These are suggestions, NOT a new reviewed policy.
            rule.update(decision='REVIEW', privileges=list(prior.get('privileges', [])),
                        reason='Previous reviewed decision '+str(prior.get('decision'))+'; revalidate against current source and catalog')
        if k.startswith('table:') and k[6:] in minimums:
            minimum = minimums[k[6:]]
            required = set(minimum.get('privileges', []))
            forbidden = set(minimum.get('forbidden', []))
            rule.update(decision='REVIEW', privileges=sorted((set(rule['privileges']) | required)-forbidden),
                        reason='Proposed previous privileges plus migration minimums; explicit review required')
        if k == 'table:flyway_schema_history':
            rule.update(decision='ALLOW', privileges=['SELECT'], reason='Read-only startup history; no write or DDL')
    draft['pending_objects'] = sorted(after.keys()-before.keys())
    draft['review_metadata'] = dict(removed_objects=sorted(before.keys()-after.keys()),
                                    changed_existing_objects=changed,
                                    missing_migration_minimums=missing)
    return draft


def generate(op, previous, current, *, migration_module, role_module):
    m, r = migration_module, role_module
    versions = [x['version'] for x in op.pending]
    m.require(bool(versions), 'No pending migrations for future policy draft')
    # No live DDL, grant, revoke or role provisioning in this path.
    minimums = {}; missing = []
    for version in versions:
        entry = op.policy.get(str(version))
        if not isinstance(entry, dict) or not isinstance(entry.get('tables'), dict):
            missing.append(version)
        else:
            minimums.update(entry['tables'])
    op.gate('future_policy_review', 'REQUIRED; clone-only draft; live migration blocked')
    op.backup()
    with op.clone() as (c, u, pw):
        op.fly(c, pw, 'validate')
        op.fly(c, pw, 'migrate', op.entries[-1]['version'])
        op.fly(c, pw, 'validate')
        m.require(not m.history_gate(m.history(c,u), op.entries), 'Future policy clone history incomplete')
        migrated = r.catalog(c,u)
        draft = build_draft(previous, current, migrated, versions, minimums, missing, r)
        draft['review_metadata'].update(source_head=op.head, previous_policy_digest=r.digest(previous),
                                        current_catalog_digest=r.digest(current), target_catalog_digest=r.digest(migrated))
        for name, value in [('future-policy-current-catalog.json',current),('future-policy-target-catalog.json',migrated),('runtime_privileges.FUTURE.DRAFT.json',draft)]:
            (op.work/name).write_text(json.dumps(value,ensure_ascii=False,indent=2),encoding='utf-8')
    op.gate('future_policy_draft', str(op.work/'runtime_privileges.FUTURE.DRAFT.json'))
    op.gate('missing_migration_minimums',missing)
    raise m.GateError('Future policy draft generated; review explicit object rules and version minimums, commit policy, reconcile existing ACL via approved role workflow, then restart. No live migration applied.')
