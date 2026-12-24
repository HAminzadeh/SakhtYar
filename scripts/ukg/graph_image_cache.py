"""Digest-pinned offline image cache; no container or volume mutations."""
import hashlib
import json
from pathlib import Path
import subprocess
import tempfile
import os


def digest(path):
    h = hashlib.sha256()
    with path.open('rb') as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b''):
            h.update(chunk)
    return h.hexdigest()


def ensure_image(run, image, env, cache):
    cache = Path(cache)
    cache.mkdir(parents=True, exist_ok=True)
    key = hashlib.sha256(image.encode()).hexdigest()
    archive, manifest = cache / (key + '.tar'), cache / (key + '.json')
    def inspect():
        data = json.loads(run(['docker','image','inspect',image],env).stdout)[0]
        if not any(x.endswith('@'+image.split('@')[1]) and x.split('@')[0] in ('neo4j','docker.io/library/neo4j') for x in data.get('RepoDigests', [])):
            raise ValueError('image digest identity not proven')
        return data['Id']
    try:
        identity = inspect()
    except subprocess.CalledProcessError:
        if archive.exists() or manifest.exists():
            if archive.is_symlink() or manifest.is_symlink():
                raise ValueError('cache symlink refused')
            record = json.loads(manifest.read_text())
            if record['image'] != image or record['sha256'] != digest(archive) or record['size'] != archive.stat().st_size:
                raise ValueError('cache integrity failed')
            run(['docker','image','load','-i',str(archive)],env,300)
            # Some Docker versions do not restore RepoDigests; fail closed.
            identity = inspect()
            if identity != record['id']:
                raise ValueError('restored image identity mismatch')
        else:
            run(['docker','pull',image],env,300)
            identity = inspect()
    if not archive.exists() and not manifest.exists():
        with tempfile.TemporaryDirectory(dir=cache) as tmp:
            tar = Path(tmp)/'image.tar'
            run(['docker','image','save','-o',str(tar),image],env,300)
            record = dict(image=image,id=identity,sha256=digest(tar),size=tar.stat().st_size)
            meta = Path(tmp)/'manifest.json'
            meta.write_text(json.dumps(record))
            os.replace(tar,archive)
            os.replace(meta,manifest)
    elif archive.is_symlink() or manifest.is_symlink() or not archive.is_file() or not manifest.is_file():
        raise ValueError('incomplete cache')
    else:
        record = json.loads(manifest.read_text())
        if record != dict(image=image,id=identity,sha256=digest(archive),size=archive.stat().st_size):
            raise ValueError('cache integrity failed')
    return identity
