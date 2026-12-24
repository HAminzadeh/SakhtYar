import argparse, hashlib, json, os, re, secrets, shutil, subprocess, sys, tempfile, time, uuid, xml.etree.ElementTree as ET
from pathlib import Path
ROOT=Path.cwd()
ARCHIVE=ROOT.parent/'DatabaseBackups/MigrationLifecycle/20261222-164043-c23a9bfb/database.dump'

def call(args, data=None, timeout=120, env=None):
    p=subprocess.run([str(x) for x in args],input=data,stdout=subprocess.PIPE,stderr=subprocess.PIPE,timeout=timeout,env=env)
    if p.returncode: raise RuntimeError(f'{Path(str(args[0])).name} {args[1]} failed (exit {p.returncode}); output withheld to protect data')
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

def graph():
    token=uuid.uuid4().hex; cid=None; net=None
    image=json.loads((ROOT/'config/ukg01/approved-images.json').read_text())['neo4j_image']
    if not re.fullmatch(r'neo4j:5\.26-community@sha256:[a-f0-9]{64}',image): raise RuntimeError('Image policy')
    info=json.loads(d('image','inspect',image))[0]
    if not any(x.endswith('@'+image.split('@')[1]) for x in info.get('RepoDigests',[])): raise RuntimeError('Image digest mismatch')
    mvn=tool('mvn.cmd' if os.name=='nt' else 'mvn'); keytool=tool('keytool')
    openssl=shutil.which('openssl') or str(Path(os.environ.get('ProgramFiles','C:/Program Files'))/'Git/mingw64/bin/openssl.exe')
    if not Path(openssl).is_file(): raise RuntimeError('OpenSSL unavailable')
    settings=ROOT/'config/ukg01/maven-central.xml'
    if not settings.is_file(): raise RuntimeError('Central settings missing')
    with tempfile.TemporaryDirectory(prefix='ukg01-tls-') as tmp:
        p=Path(tmp); cert=p/'public.crt'; key=p/'private.key'; store=p/'trust.p12'
        call([openssl,'req','-x509','-newkey','rsa:2048','-nodes','-days','1','-subj','/CN=localhost','-addext','subjectAltName=DNS:localhost,IP:127.0.0.1','-keyout',key,'-out',cert])
        call([keytool,'-importcert','-noprompt','-alias','fixture','-file',cert,'-keystore',store,'-storetype','PKCS12','-storepass','changeit'])
        password=secrets.token_hex(24); env=os.environ.copy(); env['NEO4J_AUTH']='neo4j/'+password
        try:
            net=d('network','create','--label','ukg01.final='+token,'ukg01-final-'+token).decode().strip()
            cid=fixture(info['Id'],token,['--network',net,'--hostname','ukg01-final','--memory','3g','--cpus','2','-p','127.0.0.1::7687','--mount',f'type=bind,source={p},target=/ssl/bolt,readonly','-e','NEO4J_AUTH','-e','NEO4J_server_bolt_tls__level=REQUIRED','-e','NEO4J_dbms_ssl_policy_bolt_enabled=true','-e','NEO4J_dbms_ssl_policy_bolt_base__directory=/ssl/bolt','-e','NEO4J_dbms_ssl_policy_bolt_client__auth=NONE','-e','NEO4J_server_http_enabled=false','-e','NEO4J_server_https_enabled=false','-e','NEO4J_server_memory_heap_initial__size=256m','-e','NEO4J_server_memory_heap_max__size=512m','-e','NEO4J_server_memory_pagecache_size=256m'],env)
            c=inspect(cid)
            if c['Image']!=info['Id'] or c['HostConfig']['Privileged'] or c['HostConfig']['PortBindings']['7687/tcp'][0]['HostIp']!='127.0.0.1': raise RuntimeError('Graph isolation')
            d('start',cid)
            port=d('port',cid,'7687/tcp').decode().strip()
            if not re.fullmatch(r'127\.0\.0\.1:[0-9]+',port): raise RuntimeError('Unexpected port')
            # Probe TLS from host using the exact generated trust anchor, no credentials.
            import socket, ssl
            ctx=ssl.create_default_context(cafile=str(cert))
            def probe():
                try:
                    with socket.create_connection(('127.0.0.1',int(port.split(':')[1])),3) as s:
                        with ctx.wrap_socket(s,server_hostname='localhost'): return True
                except OSError: raise RuntimeError('TLS not ready') from None
            wait(probe)
            env.update(UKG_GRAPH_LIVE_TEST='true',APP_UKG_GRAPH_ENABLED='true',APP_UKG_GRAPH_URI='bolt+s://localhost:'+port.split(':')[1],APP_UKG_GRAPH_USERNAME='neo4j',APP_UKG_GRAPH_PASSWORD=password)
            env.pop('NEO4J_AUTH',None)
            report=ROOT/'backend/modules/config/target/surefire-reports/TEST-com.sakhtyar.config.GraphConnectivityTest.xml'
            before=report.stat().st_mtime_ns if report.exists() else None
            argline=f'-Djavax.net.ssl.trustStore="{store}" -Djavax.net.ssl.trustStorePassword=changeit -Djavax.net.ssl.trustStoreType=PKCS12'
            print('Running only live Java test...',flush=True)
            call([mvn,'-B','-gs',settings,'-s',settings,'-f','backend/pom.xml','-pl','modules/config','-Dtest=GraphConnectivityTest#liveWhenExplicitlyConfigured','-DargLine='+argline,'test'],timeout=600,env=env)
            if not report.exists() or report.stat().st_mtime_ns==before: raise RuntimeError('No fresh test report')
            cases=ET.parse(report).getroot().findall('testcase')
            if len(cases)!=1 or cases[0].get('name')!='liveWhenExplicitlyConfigured' or any(cases[0].find(x) is not None for x in ('failure','error','skipped')): raise RuntimeError('Live test not verified')
            return {'status':'PASS','scope':'TEMPORARY_TLS_GRAPH_ONLY'}
        finally:
            cleanup(cid,token)
            if net:
                n=json.loads(d('network','inspect',net))[0]
                if n['Labels'].get('ukg01.final')!=token: raise RuntimeError('Network identity mismatch')
                d('network','rm',net)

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
        d('exec','-i',cid,'pg_restore','--exit-on-error','--no-owner','--no-acl','-U','postgres','-d','ukg01_recovered',data=data,timeout=900)
        q="SELECT format('SELECT count(*) FROM %I.%I;',schemaname,tablename) FROM pg_tables WHERE schemaname NOT IN ('pg_catalog','information_schema') ORDER BY schemaname,tablename"
        queries=sql('ukg01_recovered',q)
        if not queries.strip(): raise RuntimeError('No restored tables')
        counts=d('exec','-i',cid,'psql','-X','-v','ON_ERROR_STOP=1','-U','postgres','-d','ukg01_recovered','-At',data=queries,timeout=300).decode().splitlines()
        if not counts or any(not x.isdigit() for x in counts): raise RuntimeError('Invalid counts')
        return {'status':'PASS','scope':'REAL_ARCHIVE_ISOLATED_RESTORE_NO_SOURCE_BASELINE','archive_sha256':digest,'tables_counted':len(counts),'count_vector_sha256':hashlib.sha256('\n'.join(counts).encode()).hexdigest(),'image_id':image}
    finally: cleanup(cid,token)

def main():
    p=argparse.ArgumentParser(); p.add_argument('--apply',action='store_true'); a=p.parse_args()
    if not a.apply: p.error('--apply required')
    sys.path.insert(0,str(ROOT/'scripts/ukg'))
    from local_graph_bootstrap import verify_local_context
    verify_local_context(os.environ)
    results={}
    for name,fn in [('backend_live_graph',graph)]:
        print('RUN '+name,flush=True)
        try: results[name]=fn()
        except Exception as e: results[name]={'status':'BLOCKED','error':str(e) if type(e) is RuntimeError else type(e).__name__}
        print(json.dumps(results[name]),flush=True)
    report={'results':results,'overall':'PARTIAL_NO_GO'}
    path=Path(tempfile.gettempdir())/('UKG01-final-'+uuid.uuid4().hex+'.json'); path.write_text(json.dumps(report,indent=2)); print('REPORT='+str(path))
    return 0 if all(x['status']=='PASS' for x in results.values()) else 2
if __name__=='__main__': sys.exit(main())
