"""UKG-03 second, read-only evidence layer. Never publishes, commits or runs application code."""
from __future__ import annotations
import argparse
import base64
import collections
import hashlib
import json
from pathlib import Path, PurePosixPath
import re
import subprocess
import tempfile
import xml.etree.ElementTree as ET
import engineering_graph as base

BASE = '5c1a4a6ef9bda5f499ff807cce26bbf1260cc421'


def pinned_blob(root, path, oid):
    size=int(base.git(root,'cat-file','-s',oid))
    if size > base.LIMIT_BYTES: raise ValueError('source size limit')
    raw=base.git(root,'cat-file','blob',oid)
    if len(raw)!=size or hashlib.sha1(f'blob {size}\0'.encode()+raw).hexdigest()!=oid:
        raise ValueError('blob integrity mismatch')
    return raw


def shape(route):
    return re.sub(r'\{[^{}]*\}', '{}', route)


def candidate_links(snapshot, api_calls=(), entity_tables=()):
    """Unique matches only; no lexical link promoted to verified runtime knowledge."""
    links=[]; ambiguous=collections.Counter(); unknown=collections.Counter()
    facts=snapshot['facts']; by_kind=collections.defaultdict(list)
    for f in facts: by_kind[f['kind']].append(f)
    def lookup(kind, key):
        rows=collections.defaultdict(list)
        for f in by_kind[kind]: rows[key(f)].append(f)
        return rows
    def connect(src, candidates, kind):
        if len(candidates)==1:
            links.append({'from':src['id'],'to':candidates[0]['id'],'kind':kind,'confidence':'CANDIDATE',
                          'sourceEvidence':src['evidence'],'targetEvidence':candidates[0]['evidence']})
        elif candidates: ambiguous[kind]+=1
        else: unknown[kind]+=1
    declarations=lookup('SQL_TABLE_DECLARED',lambda f:f['symbol'])
    for f in by_kind['SQL_REFERENCE_DECLARED']:
        connect(f,declarations[f['target']],'DDL_REFERENCE_NAME_MATCH')
    for row in entity_tables:
        p,first,last,table=row['path'],row['first'],row['last'],row['table']
        file=snapshot['files'][p]
        if file['category']!='java' or not 1<=first<=last<=file['lines']: raise ValueError('invalid JPA evidence')
        choices=declarations[table]
        if len(choices)==1:
            links.append({'fromFile':p,'to':choices[0]['id'],'kind':'JPA_TABLE_NAME_CANDIDATE','confidence':'CANDIDATE',
                          'sourceEvidence':{'path':p,'commit':snapshot['commit'],'sha256':file['sha256'],'firstLine':first,'lastLine':last},'targetEvidence':choices[0]['evidence']})
        elif choices: ambiguous['JPA_TABLE_NAME_CANDIDATE']+=1
        else: unknown['JPA_TABLE_NAME_CANDIDATE']+=1
    # Exact FQN only, never guess from simple names or imports.
    types=lookup('TYPE',lambda f:f['symbol'])
    for kind in ('EXTENDS','IMPLEMENTS'):
        for f in by_kind[kind]: connect(f,types[f['target']],kind+'_FQN_CANDIDATE')
    # Relative TS imports resolve to pinned source files only; multiple index/extensions are ambiguous.
    paths={p for p,v in snapshot['files'].items() if v['category']=='ts'}
    import posixpath
    for f in by_kind['TS_IMPORT']:
        target=f['target']; path=f['evidence']['path']
        if not target.startswith('.'): continue
        candidate=posixpath.normpath(posixpath.join(posixpath.dirname(path),target))
        choices=sorted(paths.intersection({candidate,candidate+'.ts',candidate+'.tsx',candidate+'/index.ts',candidate+'/index.tsx'}))
        if len(choices)==1:
            links.append({'from':f['id'],'toFile':choices[0],'kind':'TS_RELATIVE_IMPORT_CANDIDATE','confidence':'CANDIDATE','sourceEvidence':f['evidence'],'targetEvidence':snapshot['files'][choices[0]]})
        elif choices: ambiguous['TS_RELATIVE_IMPORT_CANDIDATE']+=1
        else: unknown['TS_RELATIVE_IMPORT_CANDIDATE']+=1
    # API matches are structural only: imported API alias may still be shadowed at runtime.
    routes=collections.defaultdict(list); by_id={f['id']:f for f in facts}
    for r in base.route_candidates(snapshot)['routes']: routes[(r['method'],shape(r['path']))].append(r['fact'])
    for call in api_calls:
        p,line,method,route=call['path'],call['line'],call['method'],call['route']
        file=snapshot['files'][p]
        if file['category']!='ts' or not 1<=line<=file['lines']: raise ValueError('invalid route evidence')
        candidates=routes[(method,shape(route))]
        if len(candidates)==1:
            links.append({'fromFile':p,'to':candidates[0],'kind':'API_ROUTE_SHAPE_CANDIDATE','confidence':'CANDIDATE',
                          'sourceEvidence':{'path':p,'commit':snapshot['commit'],'sha256':file['sha256'],'firstLine':line,'lastLine':line},
                          'targetEvidence':by_id[candidates[0]]['evidence']})
        elif candidates: ambiguous['API_ROUTE_SHAPE_CANDIDATE']+=1
        else: unknown['API_ROUTE_SHAPE_CANDIDATE']+=1
    if len(links)>base.LIMIT_FACTS: raise ValueError('link limit')
    return {'links':links,'ambiguous':dict(ambiguous),'unmatched':dict(unknown)}


def entity_tables(root, revision, candidates):
    with tempfile.TemporaryDirectory(prefix='ukg03-jpa-') as tmp:
        aliases={}; lines=[]; total=0
        for i,(p,oid,cat) in enumerate(base.tracked(root,revision)):
            if cat!='java' or p not in candidates:continue
            raw=pinned_blob(root,p,oid);total+=len(raw)
            if total>base.LIMIT_TOTAL: raise ValueError('source total limit')
            # Select possible annotations before parse; actual facts only from compiler AST.
            if b'@' not in raw or b'Table' not in raw or b'Entity' not in raw:continue
            target=Path(tmp)/str(i)/PurePosixPath(p).name;target.parent.mkdir();target.write_bytes(raw)
            aliases[str(target)]=p;lines.append(base64.urlsafe_b64encode(str(target).encode()).decode().rstrip('='))
        return java_tables(aliases,lines)


def java_tables(aliases,lines):
    proc=subprocess.run(['java','-Xmx512m',str(Path(__file__).with_name('TraceAnnotations.java'))],input=''.join(line+'\n' for line in lines),encoding='utf-8',capture_output=True,timeout=180,env=base.safe_parser_env())
    if proc.returncode:raise RuntimeError('JPA AST adapter failed (diagnostics withheld)')
    result=[]
    for raw in proc.stdout.splitlines():
        kind,encoded,first,last,table=raw.split('\t')
        if kind!='TABLE':raise ValueError('invalid JPA response')
        result.append({'path':aliases[base.decode(encoded)],'first':int(first),'last':int(last),'table':base.decode(table)})
        if len(result)>base.LIMIT_FACTS:raise ValueError('JPA fact limit')
    return result


def ts_calls(root, revision):
    compiler=root/'frontend/node_modules/typescript/lib/typescript.js'
    if not compiler.is_file(): return None
    with tempfile.TemporaryDirectory(prefix='ukg03-trace-') as tmp:
        items=[]; total=0
        for i,(p,oid,cat) in enumerate(base.tracked(root,revision)):
            if cat!='ts': continue
            raw=pinned_blob(root,p,oid); total+=len(raw)
            if total>base.LIMIT_TOTAL: raise ValueError('source total limit')
            target=Path(tmp)/f'{i}.ts';target.write_bytes(raw);items.append({'path':p,'file':str(target)})
        result=subprocess.run(['node','--max-old-space-size=768',str(Path(__file__).with_name('trace-typescript.cjs')),str(root)],input=json.dumps(items),encoding='utf-8',capture_output=True,timeout=120,env=base.safe_parser_env())
        if result.returncode: raise RuntimeError('TS trace adapter failed (diagnostics withheld)')
        seen=set();allowed={i['path'] for i in items}; rows=[]
        for line in result.stdout.splitlines():
            item=json.loads(line);p=item['path']
            if p in seen or p not in allowed: raise ValueError('invalid TS response')
            seen.add(p)
            for call in item['rows']: rows.append({'path':p,**call})
        if seen!=allowed or len(rows)>base.LIMIT_FACTS: raise ValueError('incomplete or excessive TS response')
        return rows


def xml_report(raw):
    if len(raw)>20_000_000 or re.search(rb'<!\s*(DOCTYPE|ENTITY)',raw,re.I): raise ValueError('unsafe XML report')
    return ET.fromstring(raw)


def effective_pom_summary(raw):
    """Read Maven help:effective-pom output (externally generated; not proof of provenance)."""
    root=xml_report(raw); ns=base.MAVEN_NS
    projects=[root] if root.tag in ('project','{http://maven.apache.org/POM/4.0.0}project') else root.findall('m:project',ns)
    if not projects and root.tag=='projects': projects=root.findall('project')
    if not projects: raise ValueError('not an effective Maven model')
    modules=[]; unresolved=0
    for project in projects:
        # Effective POM reports commonly use the Maven namespace; plain XML is accepted too.
        prefix='m:' if project.tag.startswith('{') else ''
        def read(n,key): return (n.findtext(prefix+key,default='',namespaces=ns) or '').strip()
        coords=[read(project,key) for key in ('groupId','artifactId','version')]
        if not all(coords): raise ValueError('missing effective coordinate')
        deps=project.findall(f'{prefix}dependencies/{prefix}dependency',ns)
        for dep in deps:
            d=[read(dep,k) for k in ('groupId','artifactId','version')]
            unresolved+=int(any(not v or '${' in v for v in d))
        modules.append(len(deps))
    return {'projects':len(modules),'directDependencies':sum(modules),'unresolvedCoordinates':unresolved,'reportSha256':base.digest(raw),'provenance':'EXTERNAL_UNVERIFIED'}


def jacoco_summary(raw):
    # Remove only the fixed JaCoCo report DTD declaration; all other DTD/entity forms are rejected.
    original=raw
    raw=re.sub(rb'<!DOCTYPE report PUBLIC "-//JACOCO//DTD Report 1\.[01]//EN" "report\.dtd">',b'',raw,count=1)
    root=xml_report(raw)
    if root.tag!='report': raise ValueError('not a JaCoCo report')
    counters={}
    for c in root.findall('counter'):
        kind=c.attrib['type']; missed=int(c.attrib['missed']);covered=int(c.attrib['covered'])
        if kind in counters or missed<0 or covered<0: raise ValueError('invalid coverage counter')
        counters[kind]={'covered':covered,'missed':missed}
    if not counters: raise ValueError('empty coverage report')
    return {'counters':counters,'reportSha256':base.digest(original),'provenance':'EXTERNAL_UNVERIFIED'}


def prepare_semantic(root, revision, dest):
    """Copy only Git-pinned main Java blobs; no source tree edits or application execution."""
    dest=dest.absolute()
    if dest.exists() or dest.resolve().is_relative_to(root.resolve()) or not dest.parent.is_dir(): raise ValueError('new directory outside repository required')
    dest.mkdir(mode=0o700)
    total=0; count=0
    for p,oid,cat in base.tracked(root,revision):
        if cat!='java' or '/src/main/java/' not in p: continue
        raw=pinned_blob(root,p,oid); total+=len(raw)
        if total>base.LIMIT_TOTAL: raise ValueError('source total limit')
        target=dest.joinpath(*PurePosixPath(p).parts);target.parent.mkdir(parents=True,exist_ok=True);target.write_bytes(raw);count+=1
    return {'commit':revision,'javaMainFiles':count,'status':'PREPARED_NOT_ANALYZED'}


def main():
    ap=argparse.ArgumentParser(description=__doc__);ap.add_argument('--root',type=Path,default=base.ROOT);ap.add_argument('--commit',default=BASE);ap.add_argument('--typescript',action='store_true');ap.add_argument('--prepare-semantic',type=Path);ap.add_argument('--effective-pom',type=Path);ap.add_argument('--jacoco',type=Path)
    args=ap.parse_args();root=args.root.resolve()
    if args.prepare_semantic:
        print(json.dumps(prepare_semantic(root,args.commit,args.prepare_semantic),sort_keys=True));return
    snapshot=base.extract(root,args.commit,args.typescript)
    calls=ts_calls(root,args.commit) if args.typescript else None
    tables=entity_tables(root,args.commit,{f['evidence']['path'] for f in snapshot['facts'] if f['kind']=='ENTITY_CANDIDATE'})
    evidence=candidate_links(snapshot,calls or [],tables)
    result={'commit':args.commit,'baselineContentHash':snapshot['contentHash'],'files':len(snapshot['files']),
            'baselineFacts':len(snapshot['facts']),'baselineEdges':len(snapshot['edges']),
            'newCandidateLinks':dict(collections.Counter(e['kind'] for e in evidence['links'])),
            'unmatched':evidence['unmatched'],'ambiguous':evidence['ambiguous'],
            'jpaTableCandidates':len(tables),'tsApiCandidates':len(calls) if calls is not None else 'NOT_RUN','gate':'PARTIAL_NO_GO','publicationAllowed':False}
    if args.effective_pom: result['effectiveMaven']=effective_pom_summary(args.effective_pom.read_bytes())
    if args.jacoco: result['jacoco']=jacoco_summary(args.jacoco.read_bytes())
    print(json.dumps(result,sort_keys=True))

if __name__=='__main__': main()
