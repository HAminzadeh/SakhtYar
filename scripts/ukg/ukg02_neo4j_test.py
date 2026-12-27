import argparse, hashlib, json, os, re, secrets, shutil, subprocess, sys, tempfile, time, uuid, xml.etree.ElementTree as ET
from pathlib import Path
ROOT=Path.cwd()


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
    cid=d('create','--name','ukg02-stage-'+token,'--label','ukg02.stage='+token,*options,image,env=env).decode().strip()
    if not re.fullmatch('[a-f0-9]{64}',cid): raise RuntimeError('Invalid identity')
    return cid

def cleanup(cid,token):
    if cid:
        if inspect(cid)['Config']['Labels'].get('ukg02.stage')!=token: raise RuntimeError('Cleanup identity mismatch')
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
            net=d('network','create','--label','ukg02.stage='+token,'ukg02-stage-'+token).decode().strip()
            cid=fixture(info['Id'],token,['--network',net,'--hostname','ukg02-stage','--memory','3g','--cpus','2','-p','127.0.0.1::7687','--mount',f'type=bind,source={p},target=/ssl/bolt,readonly','-e','NEO4J_AUTH','-e','NEO4J_server_bolt_tls__level=REQUIRED','-e','NEO4J_dbms_ssl_policy_bolt_enabled=true','-e','NEO4J_dbms_ssl_policy_bolt_base__directory=/ssl/bolt','-e','NEO4J_dbms_ssl_policy_bolt_client__auth=NONE','-e','NEO4J_server_http_enabled=false','-e','NEO4J_server_https_enabled=false','-e','NEO4J_server_memory_heap_initial__size=256m','-e','NEO4J_server_memory_heap_max__size=512m','-e','NEO4J_server_memory_pagecache_size=256m'],env)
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
            harness=ROOT/'scripts/ukg/ukg02-neo4j'
            cp=p/'classpath.txt'
            print('Resolving pinned Java driver via Maven Central...',flush=True)
            call([mvn,'-B','-gs',settings,'-s',settings,'-f',harness/'pom.xml','org.apache.maven.plugins:maven-dependency-plugin:3.8.1:build-classpath','-Dmdep.outputFile='+str(cp)],timeout=600)
            classes=p/'classes'; classes.mkdir()
            src=ROOT/'backend/modules/knowledge/src/main/java/com/sakhtyar/knowledge/ukg'
            classpath=cp.read_text().strip()
            print('Compiling disposable adapter...',flush=True)
            call([tool('javac'),'-cp',classpath,'-d',classes,src/'GraphCore.java',src/'GraphSnapshots.java',harness/'Neo4jStaging.java',harness/'Neo4jStagingSmoke.java'],timeout=120)
            print('Running Neo4j staging integration...',flush=True)
            output=call([tool('java'),'-Djavax.net.ssl.trustStore='+str(store),'-Djavax.net.ssl.trustStorePassword=changeit','-Djavax.net.ssl.trustStoreType=PKCS12','-cp',str(classes)+os.pathsep+classpath,'com.sakhtyar.knowledge.ukg.Neo4jStagingSmoke'],timeout=180,env=env)
            if b'NEO4J STAGING PASS' not in output: raise RuntimeError('Missing integration evidence')
            print('NEO4J STAGING PASS',flush=True)
            return {'status':'PASS','scope':'DISPOSABLE_TEST_STAGING_ONLY'}
        finally:
            cleanup(cid,token)
            if net:
                n=json.loads(d('network','inspect',net))[0]
                if n['Labels'].get('ukg02.stage')!=token: raise RuntimeError('Network identity mismatch')
                d('network','rm',net)


if __name__=='__main__':
    parser=argparse.ArgumentParser();parser.add_argument('--apply',action='store_true');args=parser.parse_args()
    if not args.apply: parser.error('--apply required')
    sys.path.insert(0,str(ROOT/'scripts/ukg'))
    from local_graph_bootstrap import verify_local_context
    verify_local_context(os.environ)
    try: print(json.dumps(graph()),flush=True)
    except Exception as e:
        print('BLOCKED: '+(str(e) if type(e) is RuntimeError else type(e).__name__),flush=True);sys.exit(2)
