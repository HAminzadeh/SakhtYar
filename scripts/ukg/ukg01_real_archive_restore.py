import argparse, hashlib, json, os, re, secrets, shutil, subprocess, sys, tempfile, time, uuid, xml.etree.ElementTree as ET
from pathlib import Path
ROOT=Path.cwd()
ARCHIVE=ROOT.parent/'DatabaseBackups/MigrationLifecycle/20261222-164043-c23a9bfb/database.dump'

class MissingRole(RuntimeError):
    def __init__(self, role):
        super().__init__("Missing archive role")
        self.role = role

def call(args, data=None, timeout=120, env=None):
    p=subprocess.run([str(x) for x in args],input=data,stdout=subprocess.PIPE,stderr=subprocess.PIPE,timeout=timeout,env=env)
    if p.returncode:
        category = 'UNCLASSIFIED'
        if 'pg_restore' in args:
            raw = p.stderr.decode('utf-8', errors='replace')
            match = re.search(r'^pg_restore: error: could not execute query: ERROR: +role "([A-Za-z_][A-Za-z0-9_]{0,62})" does not exist\s*$', raw, re.MULTILINE)
            if match and not match.group(1).lower().startswith('pg_'):
                raise MissingRole(match.group(1))
            err = raw.lower()
            patterns = [('DISK_SPACE', 'no space left on device'), ('MEMORY', 'out of memory'), ('EXTENSION_UNAVAILABLE', 'extension is not available'), ('MISSING_EXTENSION_FILE', 'could not open extension control file'), ('MISSING_ROLE', r'role .* does not exist'), ('MISSING_RELATION', r'relation .* does not exist'), ('MISSING_SCHEMA', r'schema .* does not exist'), ('MISSING_TYPE', r'type .* does not exist'), ('DUPLICATE_OBJECT', 'already exists'), ('PERMISSION', 'permission denied'), ('UNSUPPORTED_PARAMETER', 'unrecognized configuration parameter'), ('VERSION_MISMATCH', 'unsupported version'), ('INVALID_ARCHIVE', 'could not read from input file'), ('CONSTRAINT', 'violates .*constraint'), ('CONNECTION', 'connection .*failed'), ('SQL_SYNTAX', 'syntax error')]
            category = next((name for name, pattern in patterns if re.search(pattern, err)), category)
        raise RuntimeError(f'{Path(str(args[0])).name} {args[1]} failed (exit {p.returncode}); category={category}; raw output withheld')
    return p.stdout

def d(*args, **kw): return call(['docker',*args],**kw)
def inspect(cid): return json.loads(d('inspect',cid))[0]
def wait(fn, seconds=180):
    end=time.monotonic()+seconds
    while time.monotonic()<end:
        try: return fn()
        except RuntimeError: print('Waiting for disposable service...',flush=True); time.sleep(5)
    raise RuntimeError('Readiness timeout')
def tool(name):
    p=shutil.which(name)
    if not p: raise RuntimeError(name+' unavailable')
    return p

def fixture(image, token, options, env=None):
    cid=d('create','--name','ukg01-final-'+token,'--label','ukg01.final='+token,*options,image,env=env).decode().strip()
    if not re.fullmatch('[a-f0-9]{64}',cid): raise RuntimeError('Invalid identity')
    return cid

def cleanup(cid,token):
    if cid:
        if inspect(cid)['Config']['Labels'].get('ukg01.final')!=token: raise RuntimeError('Cleanup identity mismatch')
        d('rm','-f','-v',cid)

def postgres():
    if not ARCHIVE.is_file() or ARCHIVE.stat().st_size!=55306169: raise RuntimeError('Expected archive missing or size changed')
    data=ARCHIVE.read_bytes(); digest=hashlib.sha256(data).hexdigest()
    if not data.startswith(b'PGDMP'): raise RuntimeError('Not custom archive')
    source=inspect('sakhtyar-local-db-1'); image=source['Image']; info=json.loads(d('image','inspect',image))[0]
    if source['Config']['Image']!='sakhtyar-local-db': raise RuntimeError('Unexpected source image')
    pgdata=next((x.split('=',1)[1] for x in info['Config'].get('Env',[]) if x.startswith('PGDATA=')), '/var/lib/postgresql/data')
    if not re.fullmatch(r'/var/lib/postgresql/(?:[A-Za-z0-9_-]+/)*[A-Za-z0-9_-]+',pgdata): raise RuntimeError('Unexpected PGDATA')
    token=uuid.uuid4().hex; cid=None; env=os.environ.copy(); env['POSTGRES_PASSWORD']=secrets.token_hex(24)
    try:
        cid=fixture(image,token,['--network','none','--memory','3g','--cpus','2','--tmpfs',pgdata+':rw,nosuid,size=2g','-e','POSTGRES_PASSWORD','-e','POSTGRES_USER=postgres','-e','POSTGRES_DB=postgres'],env)
        c=inspect(cid)
        if c['Image']!=image or c['HostConfig']['NetworkMode']!='none' or c['HostConfig'].get('PortBindings') or c['HostConfig']['Privileged'] or any(m['Type'] not in ('tmpfs','volume') or (m['Type']=='volume' and not re.fullmatch('[a-f0-9]{64}',m['Name'])) for m in c['Mounts']): raise RuntimeError('PostgreSQL isolation')
        d('start',cid)
        def sql(db,q): return d('exec',cid,'psql','-X','-v','ON_ERROR_STOP=1','-U','postgres','-d',db,'-Atc',q)
        wait(lambda:sql('postgres','SELECT 1'))
        toc=d('exec','-i',cid,'pg_restore','--list',data=data)
        if b'TABLE DATA' not in toc: raise RuntimeError('Archive has no table data')
        sql('postgres','CREATE DATABASE ukg01_recovered TEMPLATE template0')
        print('Restoring archive into disposable PostgreSQL...',flush=True)
        roles = set()
        for attempt in range(33):
            try:
                d('exec','-i',cid,'pg_restore','--single-transaction','--exit-on-error','--no-owner','--no-acl','-U','postgres','-d','ukg01_recovered',data=data,timeout=900)
                break
            except MissingRole as exc:
                role = exc.role
                if role in roles or len(roles) >= 32 or role.lower() == 'postgres':
                    raise RuntimeError('Missing role retry limit or unsafe role') from None
                sql('postgres', 'CREATE ROLE "'+role+'" NOLOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS')
                roles.add(role)
                print(f'Created isolated NOLOGIN placeholder #{len(roles)}; retrying atomic restore...', flush=True)
        else:
            raise RuntimeError('Restore retry limit')
        q="SELECT format('SELECT count(*) FROM %I.%I;',schemaname,tablename) FROM pg_tables WHERE schemaname NOT IN ('pg_catalog','information_schema') ORDER BY schemaname,tablename"
        queries=sql('ukg01_recovered',q)
        if not queries.strip(): raise RuntimeError('No restored tables')
        counts=d('exec','-i',cid,'psql','-X','-v','ON_ERROR_STOP=1','-U','postgres','-d','ukg01_recovered','-At',data=queries,timeout=300).decode().splitlines()
        if not counts or any(not x.isdigit() for x in counts): raise RuntimeError('Invalid counts')
        return {'status':'PASS','scope':'REAL_ARCHIVE_ISOLATED_RESTORE_NO_SOURCE_BASELINE','archive_sha256':digest,'placeholder_roles':len(roles),'tables_counted':len(counts),'count_vector_sha256':hashlib.sha256('\n'.join(counts).encode()).hexdigest(),'image_id':image}
    finally: cleanup(cid,token)

def main():
    p=argparse.ArgumentParser(); p.add_argument('--apply',action='store_true'); a=p.parse_args()
    if not a.apply: p.error('--apply required')
    sys.path.insert(0,str(ROOT/'scripts/ukg'))
    from local_graph_bootstrap import verify_local_context
    verify_local_context(os.environ)
    results={}
    for name,fn in [('postgres_real_archive',postgres)]:
        print('RUN '+name,flush=True)
        try: results[name]=fn()
        except Exception as e: results[name]={'status':'BLOCKED','error':str(e) if type(e) is RuntimeError else type(e).__name__}
        print(json.dumps(results[name]),flush=True)
    report={'results':results,'scope':'POSTGRES_RETRY_ONLY','overall':'PARTIAL_NO_GO'}
    path=Path(tempfile.gettempdir())/('UKG01-final-'+uuid.uuid4().hex+'.json'); path.write_text(json.dumps(report,indent=2)); print('REPORT='+str(path))
    return 0 if all(x['status']=='PASS' for x in results.values()) else 2
if __name__=='__main__': sys.exit(main())
