#!/usr/bin/env python3
"""Opt-in migration of the existing local runtime secret out of the Compose env file.
No database operations, no password rotation, no secret output or unprotected backup.
"""
from __future__ import annotations
import argparse, csv, getpass, os, re, subprocess, sys, tempfile
from pathlib import Path

USER = 'SAKHTYAR_RUNTIME_DB_USER'
PASSWORD = 'SAKHTYAR_RUNTIME_DB_PASSWORD'
SEED = 'APP_DEV_SEED_ENABLED'
ROLE = 'sakhtyar_runtime'
KEY = re.compile(r'^\s*(?:export\s+)?([A-Za-z_][A-Za-z0-9_]*)\s*=\s*(.*)$')
SAFE = re.compile(r'[A-Za-z0-9_.~-]{24,}')
class Blocked(RuntimeError): pass

def require(ok,msg):
    if not ok: raise Blocked(msg)
def parse(text, wanted):
    vals={}
    for line in text.splitlines():
        m=KEY.fullmatch(line)
        if m and m[1] in wanted:
            require(m[1] not in vals,'Duplicate local setting: '+m[1]+'; resolve privately')
            vals[m[1]]=m[2].strip()
    return vals

def clean_shared(text):
    result=[]; found=False
    for line in text.splitlines(keepends=True):
        m=KEY.fullmatch(line.rstrip('\r\n'))
        if m and m[1] in (USER,PASSWORD): continue
        if m and m[1]==SEED:
            require(not found,'Duplicate dev-seed setting; resolve privately'); found=True
            eol='\r\n' if line.endswith('\r\n') else '\n' if line.endswith('\n') else ''
            result.append(SEED+'=false'+eol)
        else: result.append(line)
    if not found:
        if result and not result[-1].endswith(('\n','\r')): result.append('\n')
        result.append(SEED+'=false\n')
    return ''.join(result)

def run(command):
    p=subprocess.run(command,stdout=subprocess.PIPE,stderr=subprocess.PIPE)
    require(p.returncode==0,'Local permission or Git check failed; no secret printed')
    return p.stdout

def restrict(path):
    if os.name=='nt':
        output=run(['whoami','/user','/fo','csv','/nh']).decode('utf-8',errors='replace')
        sid=re.search(r'S-1-\d+(?:-\d+)+',output)
        require(sid is not None,'Cannot identify Windows user SID')
        # Temp file is newly created and has only inherited ACLs. Remove those
        # after adding explicit full access to this Windows identity and SYSTEM.
        run(['icacls',str(path),'/grant:r','*'+sid.group()+':(F)','*S-1-5-18:(F)'])
        run(['icacls',str(path),'/inheritance:r'])
    else: os.chmod(path,0o600)

def protected_write(path, content):
    path.parent.mkdir(parents=True,exist_ok=True)
    fd,tmp=tempfile.mkstemp(prefix='.runtime-secret-',dir=path.parent)
    os.close(fd); tmp=Path(tmp)
    try:
        restrict(tmp)
        with tmp.open('wb') as f:
            f.write(content); f.flush(); os.fsync(f.fileno())
        os.replace(tmp,path)
    finally:
        if tmp.exists(): tmp.unlink()

def read(path):
    if not path.exists(): return ''
    with path.open('r',encoding='utf-8-sig',newline='') as f: return f.read()

def configure(root):
    # Normalize the repository path before comparing with resolved children.
    root = Path(root).resolve(strict=True)
    shared=root/'.env.observability.local'; private=root/'.local/runtime-db.properties'
    require(shared.is_file(),'Local Compose environment file missing; do not create a replacement')
    for p in (shared,private):
        require(root in p.resolve().parents and not p.is_symlink()
                and (not p.exists() or p.is_file()),'Unsafe local configuration path')
        rel=p.relative_to(root).as_posix()
        run(['git','-C',str(root),'check-ignore','--quiet','--',rel])
        tracked=subprocess.run(['git','-C',str(root),'ls-files','--error-unmatch','--',rel],capture_output=True)
        require(tracked.returncode==1,'Secret configuration must not be tracked by Git')
    original=read(shared); existing=read(private)
    a=parse(original,{USER,PASSWORD,SEED}); b=parse(existing,{USER,PASSWORD})
    for values in (a,b):
        require(values.get(USER,ROLE)==ROLE,'Unexpected runtime user; inspect local settings privately')
    if a.get(PASSWORD) and b.get(PASSWORD):
        require(a[PASSWORD]==b[PASSWORD],'Conflicting runtime passwords; reconcile locally without revealing them')
    password=b.get(PASSWORD) or a.get(PASSWORD)
    if not password:
        password=getpass.getpass('Existing sakhtyar_runtime password (not echoed): ')
        require(password==getpass.getpass('Repeat existing password: '),'Passwords differ')
    # The previous installer generated a 48-character hexadecimal secret.
    # Refuse ambiguous dotenv quoting, escaping and Spring placeholders rather
    # than silently change the actual credential. Special passwords may be
    # set directly in a private IDE environment instead, by the operator.
    require(SAFE.fullmatch(password) is not None,'Automatic move supports unquoted safe ASCII secrets of 24+ characters; use private IDE environment for other formats')
    remaining=[line for line in existing.splitlines() if not (KEY.fullmatch(line) and KEY.fullmatch(line)[1] in (USER,PASSWORD))]
    payload='\n'.join(remaining+[USER+'='+ROLE,PASSWORD+'='+password])+'\n'
    # Write destination first; verify its contents, then remove shared entries.
    require(read(shared)==original and read(private)==existing,'Local settings changed during review; retry')
    protected_write(private,payload.encode('utf-8'))
    require(parse(read(private),{USER,PASSWORD})=={USER:ROLE,PASSWORD:password},'Private setting verification failed; shared file retained')
    require(read(shared)==original,'Shared settings changed; private copy retained, inspect locally')
    updated=clean_shared(original)
    if updated!=original: protected_write(shared,updated.encode('utf-8'))
    require(PASSWORD not in parse(read(shared),{USER,PASSWORD}) and USER not in parse(read(shared),{USER,PASSWORD}),'Shared runtime settings remain')
    print('[Local config] PASS: private runtime credentials retained; shared keys removed; legacy DevSeed=false.')
    print('[Local config] Restart local Compose via normal IntelliJ startup; existing containers may retain old environment until recreated. Remove duplicate IDE environment overrides. No database changes.')

def main():
    p=argparse.ArgumentParser(); p.add_argument('--root',required=True); p.add_argument('--accept-local-config',action='store_true'); a=p.parse_args()
    require(a.accept_local_config,'Explicit --accept-local-config required')
    configure(Path(a.root).resolve())
if __name__=='__main__':
    try: main()
    except (Blocked,OSError,ValueError) as exc:
        # OSError can include file paths; never include values or file contents.
        print('[Local config] BLOCKED: '+(str(exc) if isinstance(exc,Blocked) else type(exc).__name__),file=sys.stderr); sys.exit(1)
