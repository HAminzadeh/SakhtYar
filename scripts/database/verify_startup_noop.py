#!/usr/bin/env python3
"""Read the latest guarded Startup report; never execute a migration or restore."""
from __future__ import annotations
import argparse, json, subprocess, sys
from pathlib import Path

class NoopError(RuntimeError): pass

def verify(report, head, target):
    gates=report.get('gates',{})
    if report.get('mode')!='Startup' or report.get('status')!='PASS' or report.get('head')!=head or report.get('target')!=target:
        raise NoopError('Latest Startup report is not a successful run for current Git HEAD and migration target')
    if report.get('pending')!=[] or gates.get('pending_versions')!=[] or gates.get('schema_history')!='CURRENT' or gates.get('startup_migration')!='NOOP; database already current' or gates.get('live_flyway_checksum')!='PASS' or gates.get('runtime_policy')!='PASS':
        raise NoopError('Latest Startup report does not prove current schema and verified NOOP')
    forbidden={'backup_archive','restore_drill','clone_migration','clone_cleanup','live_apply','post_migration_schema_comparison'}
    if forbidden.intersection(gates): raise NoopError('NOOP report unexpectedly contains promotion or clone/backup gates')
    return True

def latest_startup(home):
    for p in sorted(home.glob('*/report.json'),key=lambda x:x.parent.name,reverse=True):
        try: report=json.loads(p.read_text(encoding='utf-8-sig'))
        except (OSError,ValueError): raise NoopError('Unparseable recent lifecycle report; inspect privately') from None
        if report.get('mode')=='Startup': return p,report
    raise NoopError('No Startup report; stop and run local IntelliJ profile once after committing source')

def main():
    import migration_lifecycle as m
    p=argparse.ArgumentParser();p.add_argument('--root',required=True);a=p.parse_args();root=Path(a.root).resolve()
    head=m.git(root,'rev-parse','HEAD'); target=m.inventory(root/m.MIG)[-1]['version']
    path,report=latest_startup(root.parent/'DatabaseBackups'/'MigrationLifecycle')
    verify(report,head,target)
    print('[NOOP] PASS: current source target V'+str(target)+'; no backup, clone or live apply in latest Startup report')
    print('[NOOP] Report: '+str(path))
if __name__=='__main__':
    try: main()
    except (NoopError,OSError,ValueError,RuntimeError) as e:
        print('[NOOP] BLOCKED: '+str(e),file=sys.stderr);sys.exit(1)
