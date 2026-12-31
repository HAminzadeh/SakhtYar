"""Build-only conversion of AUTO-01 evidence to a canonical artifact-bound manifest."""
from __future__ import annotations
import argparse, hashlib, json, re, subprocess, struct
from pathlib import Path, PurePosixPath

REQUIRED=('baseline','candidateLinks','sourceExtensions','pinnedWorkspace','javaMaven','typescript','jacoco','integrity')
HEX=re.compile(r'[a-f0-9]{64}')
LABEL=re.compile(r'[A-Za-z0-9_.:/-]{1,120}')
def sha(b):return hashlib.sha256(b).hexdigest()
def digest(*values):
    h=hashlib.sha256()
    for v in values:
        b=v.encode();h.update(struct.pack('>I',len(b)));h.update(b)
    return h.hexdigest()
def canonical(d):return json.dumps(d,ensure_ascii=True,sort_keys=True,separators=(',',':')).encode()
def token(x):
    if not isinstance(x,str) or not HEX.fullmatch(x):raise ValueError('HASH_TOKEN')
    return x
def label(x):
    if not isinstance(x,str) or not LABEL.fullmatch(x):raise ValueError('LABEL_TOKEN')
    return x
def git(repo,*args):return subprocess.check_output(['git','-C',str(repo),*args],stderr=subprocess.DEVNULL)
def build(data,revision):
    if not re.fullmatch(r'[a-f0-9]{40,64}',revision):raise ValueError('REVISION')
    data=dict(data)
    if token(data.pop('contentHash'))!=sha(canonical(data)):raise ValueError('SOURCE_MANIFEST_HASH')
    if data['schema']!='ukg03-auto01-manifest/1' or data['revision']!=revision or data['draft'] is not True or data['publicationAllowed'] is not False:raise ValueError('SOURCE_MANIFEST_PROVENANCE')
    if any(data['stages'].get(k)!='PASS' for k in REQUIRED):raise ValueError('SOURCE_STAGES_INCOMPLETE')
    source=token(data['sourceManifestHash'])
    fs={};es={};mapping={};groups={};expected={}
    def edge(key,witness):
        witnesses=es.setdefault(key,set());witnesses.add(witness)
        if len(witnesses)>16:raise ValueError("EDGE_EVIDENCE_LIMIT")
    if len(data['facts'])+len(data['edges'])>400000:raise ValueError('SOURCE_GRAPH_LIMIT')
    for f in data['facts']:
        old=token(f['id']);e=f['evidence'];path=e['path']
        if not isinstance(path,str) or PurePosixPath(path).is_absolute() or '..' in PurePosixPath(path).parts or '\\' in path or ':' in path or len(path)>1024:raise ValueError('SOURCE_PATH')
        if e['commit']!=revision:raise ValueError('FACT_REVISION')
        if old in groups:raise ValueError('DUPLICATE_SOURCE_ID')
        kind=label(f['kind']);sym=token(f['symbolHash']);sourcehash=token(e['sha256'])
        # Old baseline IDs are content-defined; overlay IDs include revision.
        identity=digest('SOURCE',path,kind,sym,str(e['firstLine']),str(e['lastLine']),str(e.get('utf16Start')))
        confidence=f.get('confidence','SOURCE_EVIDENCE')
        confidence='SOURCE_EVIDENCE' if isinstance(confidence,(float,int)) else label(confidence)
        extractor=label(f.get('extractor','engineering-graph/legacy'))
        first,last=e['firstLine'],e['lastLine']
        if type(first) is not int or type(last) is not int or first<0 or last<first or last>2147483647:raise ValueError('EVIDENCE_LINES')
        groups[old]=(identity,kind,sourcehash,confidence,extractor,path,sym,first,last,label(f.get('extractorVersion','UNKNOWN')))
    counts={}
    for v in groups.values():counts[v[0]]=counts.get(v[0],0)+1
    for old,v in groups.items():
        identity,kind,sourcehash,confidence,extractor,path,sym,first,last,extractor_version=v
        # Reject ambiguous stable identities rather than invent lineage or hide collisions.
        if counts[identity]>1:identity=digest(identity,old);confidence='CANDIDATE'
        mapping[old]=identity
        if identity in fs:raise ValueError('STABLE_ID_COLLISION')
        fs[identity]=(kind,digest(kind,sourcehash,sym,extractor),extractor,confidence,sha(path.encode()),sourcehash,str(first),str(last),extractor_version)
        if kind in ('SQL_TABLE_DECLARED','SQL_COLUMN_DECLARED'):
            typ='EXPECTED_TABLE' if kind=='SQL_TABLE_DECLARED' else 'EXPECTED_COLUMN'
            key=digest(typ,sym);expected[key]=(typ,sym);edge((identity,key,'SOURCE_NAME_EXPECTATION','CANDIDATE'),digest('NAME_WITNESS',old,revision))
        if '/db/migration/' in path:
            m=re.fullmatch(r'V([0-9]+)__[^/]+\.sql',PurePosixPath(path).name)
            if m:
                sym=sha(m[1].encode());typ='EXPECTED_MIGRATION';key=digest(typ,sym);expected[key]=(typ,sym);edge((identity,key,'SOURCE_MIGRATION_EXPECTATION','CANDIDATE'),digest('MIGRATION_WITNESS',old,revision))
    for key,(typ,sym) in expected.items():
        if key in fs:raise ValueError('EXPECTATION_COLLISION')
        fs[key]=(typ,sym,'ukg03-auto02/1','CANDIDATE')
    seen=set()
    for e in data['edges']:
        old=token(e['id'])
        if old in seen or e['revision']!=revision:raise ValueError('EDGE_INTEGRITY')
        seen.add(old)
        edge((mapping[e['from']],mapping[e['to']],label(e['kind']),label(e.get('confidence','SOURCE_EVIDENCE'))),digest('SOURCE_EDGE_WITNESS',old,revision,label(e.get('extractor','UNKNOWN'))))
    if not fs or not es or len(fs)+len(es)>400000:raise ValueError('GRAPH_LIMIT')
    lines=['\t'.join(('F',k,*v)) for k,v in fs.items()]+['\t'.join(('E',*v,','.join(sorted(witnesses)))) for v,witnesses in es.items()]
    build_id=digest('AUTO02_BUILD',revision,source,sha(canonical(data)))
    raw=('\t'.join(('UKG03-AUTO03-MANIFEST/2',revision,build_id,source,'COMPLETE_DRAFT'))+'\n'+'\n'.join(sorted(lines))+'\n').encode('ascii')
    if len(raw)>100_000_000:raise ValueError('MANIFEST_LIMIT')
    return raw,build_id
def main():
    p=argparse.ArgumentParser(description=__doc__);p.add_argument('--repo',type=Path,required=True);p.add_argument('--input',type=Path,required=True);p.add_argument('--output-dir',type=Path,required=True);a=p.parse_args()
    root=a.repo.resolve();out=a.output_dir.resolve()
    if out.is_relative_to(root) or out.exists():raise ValueError('NEW_PRIVATE_OUTPUT_REQUIRED')
    revision=git(root,'rev-parse','HEAD').decode().strip()
    if git(root,'status','--porcelain=v1','--untracked-files=normal'):raise ValueError('DIRTY_BUILD_NOT_ARTIFACT_ELIGIBLE')
    if a.input.stat().st_size>150_000_000:raise ValueError('INPUT_LIMIT')
    raw,bid=build(json.loads(a.input.read_bytes()),revision)
    if git(root,'rev-parse','HEAD').decode().strip()!=revision or git(root,'status','--porcelain=v1','--untracked-files=normal'):raise ValueError('SOURCE_CHANGED')
    target=out/'META-INF/ukg';target.mkdir(parents=True)
    (target/'auto02.manifest').write_bytes(raw)
    (out/'build-parameters.json').write_text(json.dumps({'revision':revision,'buildId':bid,'manifestSha256':sha(raw)},indent=2),encoding='utf-8')
    print(json.dumps({'revision':revision,'buildId':bid,'manifestSha256':sha(raw),'publicationAllowed':False}))
if __name__=='__main__':main()
