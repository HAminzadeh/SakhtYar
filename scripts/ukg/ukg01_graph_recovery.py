import json, os, re, subprocess, time, uuid
from pathlib import Path

def run(*args, data=None, timeout=180):
    return subprocess.run(['docker',*args],input=data,stdout=subprocess.PIPE,stderr=subprocess.STDOUT if args[0]=='logs' else subprocess.PIPE,check=True,timeout=timeout).stdout

def smoke(root):
    from local_graph_bootstrap import verify_local_context
    verify_local_context(os.environ)
    image=json.loads((root/'config/ukg01/approved-images.json').read_text())['neo4j_image']
    if not re.fullmatch(r'neo4j:5\.26-community@sha256:[a-f0-9]{64}',image): raise ValueError('image policy')
    info=json.loads(run('image','inspect',image))[0]
    if not any(x in info['RepoDigests'] for x in ('neo4j@'+image.split('@')[1],'docker.io/library/neo4j@'+image.split('@')[1])): raise ValueError('digest')
    token=uuid.uuid4().hex; name='ukg01-graph-recovery-'+token; volume=name+'-data'; cid=None
    run('volume','create','--label','ukg01.recovery='+token,volume)
    try:
        cid=run('create','--name',name,'--label','ukg01.recovery='+token,'--network','none','--hostname','ukg01-recovery','--add-host','ukg01-recovery:127.0.0.1','--memory','3g','--cpus','2','--mount','type=volume,source='+volume+',target=/data','-e','NEO4J_AUTH=none','-e','NEO4J_server_default__listen__address=127.0.0.1','-e','NEO4J_server_bolt_advertised__address=127.0.0.1:7687','-e','NEO4J_server_http_enabled=false','-e','NEO4J_server_memory_heap_initial__size=256m','-e','NEO4J_server_memory_heap_max__size=512m','-e','NEO4J_server_memory_pagecache_size=256m',info['Id']).decode().strip()
        if not re.fullmatch('[a-f0-9]{64}',cid): raise ValueError('identity')
        def identity():
            c=json.loads(run('inspect',cid))[0]
            if c['Config']['Labels'].get('ukg01.recovery')!=token or c['Image']!=info['Id'] or c['HostConfig']['NetworkMode']!='none' or c['HostConfig'].get('PortBindings'): raise ValueError('isolation')
            if any(m['Type']!='volume' for m in c['Mounts']): raise ValueError('mount')
            if not any(m['Name']==volume and m['Destination']=='/data' for m in c['Mounts']): raise ValueError('volume')
        identity()
        def query(q): return run('exec','-i',cid,'cypher-shell','--address','bolt://127.0.0.1:7687','--format','plain',data=(q+';\n').encode(),timeout=20).decode().strip()
        def start():
            identity(); run('start',cid)
            run('exec',cid,'getent','hosts','ukg01-recovery',timeout=10)
            print('Neo4j: waiting for isolated fixture',flush=True)
            deadline=time.monotonic()+150; last='no response'; next_report=0
            while time.monotonic()<deadline:
                state=json.loads(run('inspect',cid))[0]['State']
                if not state['Running']:
                    print(run('logs','--tail','40',cid).decode(errors='replace'),flush=True)
                    raise RuntimeError('fixture exited: '+str(state['ExitCode']))
                try:
                    if query('RETURN 1 AS ready').splitlines()[-1]=='1':
                        print('Neo4j: ready',flush=True); return
                except subprocess.CalledProcessError as e:
                    last=(e.stderr or b'').decode(errors='replace')[-1000:]
                except (subprocess.TimeoutExpired,IndexError) as e: last=type(e).__name__
                if time.monotonic()>=next_report:
                    print('Neo4j readiness: '+last,flush=True); next_report=time.monotonic()+15
                time.sleep(2)
            print(run('logs','--tail','40',cid).decode(errors='replace'),flush=True)
            raise RuntimeError('readiness timeout: '+last)
        def stop():
            print('Neo4j: stopping fixture',flush=True); run('stop','-t','60',cid)
        def admin(*args):
            identity()
            print('Neo4j admin: '+args[1],flush=True); return run('run','--rm','--network','none','--hostname','ukg01-recovery','--add-host','ukg01-recovery:127.0.0.1','--memory','3g','--volumes-from',cid,'--user','neo4j','--entrypoint','neo4j-admin',info['Id'],*args,timeout=300)
        start(); query("CREATE (:RecoveryFixture {id:1,value:'alpha'}),(:RecoveryFixture {id:2,value:'beta'})")
        check="MATCH (n:RecoveryFixture) RETURN n.id AS id,n.value AS value ORDER BY id"
        expected=query(check)
        if 'alpha' not in expected or 'beta' not in expected: raise ValueError('fixture')
        stop(); start()
        if query(check)!=expected: raise ValueError('restart')
        stop(); admin('database','dump','neo4j','--to-path=/data')
        digest=run('run','--rm','--network','none','--volumes-from',cid,'--entrypoint','sha256sum',info['Id'],'/data/neo4j.dump').decode().split()[0]
        if not re.fullmatch('[a-f0-9]{64}',digest): raise ValueError('archive hash')
        start(); query('MATCH (n:RecoveryFixture) DETACH DELETE n'); stop()
        admin('database','load','neo4j','--from-path=/data','--overwrite-destination=true')
        start()
        if query(check)!=expected: raise ValueError('restore')
        return {'status':'PASS','scope':'SYNTHETIC_NEO4J_ONLY','archive_sha256':digest,'restart':'PASS','restore':'PASS'}
    finally:
        if cid and re.fullmatch('[a-f0-9]{64}',cid):
            identity(); run('rm','-f','-v',cid)
        v=json.loads(run('volume','inspect',volume))[0]
        if v['Labels'].get('ukg01.recovery')!=token: raise ValueError('cleanup identity')
        run('volume','rm',volume)

if __name__=='__main__':
    import argparse
    p=argparse.ArgumentParser(); p.add_argument('--apply',action='store_true'); a=p.parse_args()
    if not a.apply: p.error('--apply required')
    try: print(json.dumps(smoke(Path(__file__).resolve().parents[2])))
    except Exception as e: print(json.dumps({'status':'BLOCKED','error':type(e).__name__,'detail':str(e)})); raise SystemExit(2)
