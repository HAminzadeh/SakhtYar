"""Synthetic PostgreSQL recovery smoke; never connects to an existing DB."""
import argparse
import hashlib
import json
import os
import re
import subprocess
import time
import uuid
from pathlib import Path


def run(args, timeout=60, data=None):
    return subprocess.run(args, input=data, stdout=subprocess.PIPE,
                          stderr=subprocess.PIPE, timeout=timeout, check=True).stdout


def validate_image(image, info):
    if not re.fullmatch(r'(?:docker.io/library/)?postgres:17[\w.-]*@sha256:[0-9a-f]{64}', image):
        raise ValueError('Approved PostgreSQL 17 digest required')
    digest = image.split('@')[1]
    if not set(info.get('RepoDigests', [])) & {'postgres@'+digest, 'docker.io/library/postgres@'+digest}:
        raise ValueError('Local image digest not verified')
    return info['Id']


def smoke(image):
    from local_graph_bootstrap import verify_local_context
    verify_local_context(os.environ)
    image_id = validate_image(image, json.loads(run(['docker','image','inspect',image]))[0])
    token = uuid.uuid4().hex
    name = 'sakhtyar-ukg01-recovery-'+token
    cid = None
    try:
        cid = run(['docker','create','--name',name,'--label','ukg01.recovery='+token,
                   '--network','none','--memory','1g','--cpus','1',
                   '--tmpfs','/var/lib/postgresql/data:rw,nosuid,size=512m',
                   '-e','POSTGRES_HOST_AUTH_METHOD=trust', '-e','POSTGRES_DB=synthetic',image_id]).decode().strip()
        if not re.fullmatch(r'[0-9a-f]{64}',cid):
            raise ValueError('Invalid container identity')
        info=json.loads(run(['docker','inspect',cid]))[0]
        if info['Image']!=image_id or info['HostConfig']['NetworkMode']!='none' or info['HostConfig'].get('PortBindings') or any(m['Type']!='tmpfs' for m in info.get('Mounts',[])):
            raise ValueError('Disposable isolation not verified')
        run(['docker','start',cid])
        def sql(db, query):
            return run(['docker','exec',cid,'psql','-X','-v','ON_ERROR_STOP=1','-U','postgres','-d',db,'-Atc',query])
        for _ in range(60):
            try:
                sql('synthetic','SELECT 1'); break
            except subprocess.CalledProcessError:
                time.sleep(2)
        else: raise RuntimeError('Disposable database not ready')
        sql('synthetic','CREATE TABLE fixture(id integer PRIMARY KEY, value text); INSERT INTO fixture VALUES (1,\'alpha\'),(2,\'beta\');')
        query="SELECT count(*) || ':' || md5(string_agg(id::text || value, ',' ORDER BY id)) FROM fixture"
        expected=sql('synthetic',query)
        archive=run(['docker','exec',cid,'pg_dump','-U','postgres','-Fc','synthetic'])
        run(['docker','exec','-i',cid,'pg_restore','--list'],data=archive)
        sql('postgres','CREATE DATABASE recovered')
        run(['docker','exec','-i',cid,'pg_restore','--exit-on-error','-U','postgres','-d','recovered'],data=archive)
        if sql('recovered',query)!=expected: raise ValueError('Recovery count/hash mismatch')
        return {'status':'PASS','scope':'SYNTHETIC_POSTGRES_ONLY','archive_sha256':hashlib.sha256(archive).hexdigest(),'count_hash':expected.decode().strip()}
    finally:
        if cid and re.fullmatch(r'[0-9a-f]{64}',cid):
            info=json.loads(run(['docker','inspect',cid]))[0]
            if info['Config']['Labels'].get('ukg01.recovery')!=token: raise RuntimeError('Cleanup identity mismatch')
            run(['docker','rm','-f','-v',cid])


if __name__=='__main__':
    p=argparse.ArgumentParser(); p.add_argument('--image',required=True); p.add_argument('--apply',action='store_true'); a=p.parse_args()
    if not a.apply: p.error('--apply required to create disposable container')
    try: print(json.dumps(smoke(a.image)))
    except Exception as e:
        print(json.dumps({'status':'BLOCKED','error':type(e).__name__})); raise SystemExit(2)
