#!/usr/bin/env python3
"""Opt-in migration of the existing local runtime secret out of the Compose env file.
No database operations, no password rotation, no secret output or unprotected backup.
"""
from __future__ import annotations
import argparse, os, re, subprocess, sys, tempfile
from pathlib import Path

USER = 'SAKHTYAR_RUNTIME_DB_USER'
PASSWORD = 'SAKHTYAR_RUNTIME_DB_PASSWORD'
SEED = 'APP_DEV_SEED_ENABLED'
ROLE = 'sakhtyar_runtime'
# Both source and destination are Spring .properties imports. Move the exact
# existing assignment, not a dotenv-decoded or re-escaped password.
ASSIGN = re.compile(r'^[ \t]*([A-Za-z_][A-Za-z0-9_]*)[ \t]*=(.*)$')
WATCH = {USER,PASSWORD,SEED}

class Blocked(RuntimeError): pass

def require(ok,msg):
    if not ok: raise Blocked(msg)
def lines(text):
    return [x for x in re.findall(r'[^\r\n]*(?:\r\n|\r|\n|$)',text) if x]

def assignments(text, wanted):
    result={}
    for line in lines(text):
        raw=line.rstrip('\r\n')
        stripped=raw.lstrip(' \t')
        if not stripped or stripped.startswith(('#','!')): continue
        require('\x00' not in raw,'Invalid local property format')
        require((len(raw)-len(raw.rstrip('\\')))%2==0,
                'Multiline property is unsupported; original settings retained')
        m=ASSIGN.fullmatch(raw)
        if m and m[1] in wanted:
            require(m[1] not in result,'Duplicate local setting: '+m[1]+'; original settings retained')
            result[m[1]]=(raw,m[2])
        else:
            # Do not mistake alternate Java properties delimiters, export,
            # or a direct Spring alias for an absent canonical setting.
            candidate=re.match(r'^(?:export[ \t]+)?([^=: \t]+)',stripped)
            if candidate:
                name=candidate[1]
                normalized=re.sub(r'[-_.]','',name).upper()
                aliases={re.sub(r'[-_.]','',k).upper() for k in wanted}
                if PASSWORD in wanted: aliases.add('SPRINGDATASOURCEPASSWORD')
                if USER in wanted: aliases.add('SPRINGDATASOURCEUSERNAME')
                if SEED in wanted: aliases.add('APPDEVSEEDENABLED')
                require(normalized not in aliases,'Ambiguous local setting syntax or alias; original settings retained')
    return result

def parse(text, wanted):
    return {key:value.strip() for key,(_,value) in assignments(text,wanted).items()}

def clean_shared(text):
    assignments(text,WATCH)
    result=[]; found=False
    eol='\r\n' if '\r\n' in text else '\n'
    for line in lines(text):
        m=ASSIGN.fullmatch(line.rstrip('\r\n'))
        if m and m[1] in (USER,PASSWORD): continue
        if m and m[1]==SEED:
            found=True
            ending=line[len(line.rstrip('\r\n')):]
            result.append(SEED+'=false'+ending)
        else: result.append(line)
    if not found:
        if result and not result[-1].endswith(('\n','\r')): result.append(eol)
        result.append(SEED+'=false'+eol)
    return ''.join(result)

def private_payload(shared, private):
    a=assignments(shared,WATCH); b=assignments(private,WATCH)
    for values in (a,b):
        require(USER not in values or values[USER][1].strip()==ROLE,
                'Unexpected runtime user; original settings retained')
    require(SEED not in b,'Unexpected DevSeed setting in private runtime file')
    if PASSWORD in a and PASSWORD in b:
        require(a[PASSWORD][1]==b[PASSWORD][1],
                'Conflicting runtime passwords; original settings retained')
    entry=b.get(PASSWORD) or a.get(PASSWORD)
    require(entry is not None and bool(entry[1].strip()),
            'Existing runtime password missing or blank; original settings retained')
    # Preserve the full original physical property assignment exactly. Quotes,
    # punctuation, backslash escapes and trailing spaces are not reinterpreted.
    # A continuation was already rejected before reaching this point.
    remaining=[line for line in lines(private)
               if not (ASSIGN.fullmatch(line.rstrip('\r\n')) and
                       ASSIGN.fullmatch(line.rstrip('\r\n'))[1] in (USER,PASSWORD))]
    eol='\r\n' if '\r\n' in private or (not private and '\r\n' in shared) else '\n'
    if remaining and not remaining[-1].endswith(('\n','\r')): remaining.append(eol)
    payload=''.join(remaining)+USER+'='+ROLE+eol+entry[0]+eol
    require(assignments(payload,{USER,PASSWORD})[PASSWORD]==entry,
            'Private assignment verification failed; original settings retained')
    return payload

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
    fd,tmp=tempfile.mkstemp(prefix='.runtime-secret-',suffix='.tmp',dir=path.parent)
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
    # Capture bytes to detect concurrent edits and preserve any UTF-8 BOM.
    original_bytes=shared.read_bytes(); existing_bytes=private.read_bytes() if private.exists() else None
    original=original_bytes.decode('utf-8-sig'); existing=(existing_bytes or b'').decode('utf-8-sig')
    payload=private_payload(original,existing)
    updated=clean_shared(original)
    require(parse(updated,WATCH)=={SEED:'false'},'Shared runtime settings cleanup is unsafe')
    def snapshot(path): return path.read_bytes() if path.exists() else None
    def encode_like(text, old):
        return (b'\xef\xbb\xbf' if old and old.startswith(b'\xef\xbb\xbf') else b'')+text.encode('utf-8')
    private_bytes=encode_like(payload,existing_bytes)
    shared_bytes=encode_like(updated,original_bytes)
    require(snapshot(shared)==original_bytes and snapshot(private)==existing_bytes,
            'Local settings changed during review; retry')
    # Always use a new ACL-restricted file, even when re-running, so inherited
    # or broad old file permissions are not carried forward.
    protected_write(private,private_bytes)
    require(snapshot(private)==private_bytes,'Private setting verification failed; shared file retained')
    require(snapshot(shared)==original_bytes,'Shared settings changed; private copy retained, inspect locally')
    if shared_bytes!=original_bytes: protected_write(shared,shared_bytes)
    require(snapshot(shared)==shared_bytes,'Shared settings verification failed; private copy retained')
    print('[Local config] PASS: private runtime credentials retained; shared keys removed; legacy DevSeed=false.')
    print('[Local config] No IDE environment changes required. Normal local startup verifies actual JDBC login. No database changes.')

def main():
    p=argparse.ArgumentParser(); p.add_argument('--root',required=True); p.add_argument('--accept-local-config',action='store_true'); a=p.parse_args()
    require(a.accept_local_config,'Explicit --accept-local-config required')
    configure(Path(a.root).resolve())
if __name__=='__main__':
    try: main()
    except (Blocked,OSError,ValueError) as exc:
        # OSError can include file paths; never include values or file contents.
        print('[Local config] BLOCKED: '+(str(exc) if isinstance(exc,Blocked) else type(exc).__name__),file=sys.stderr); sys.exit(1)
