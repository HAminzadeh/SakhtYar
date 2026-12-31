"""Conservative source-attributed extensions: no execution of application sources."""
import ast
import collections
import hashlib
import json
import re
from pathlib import PurePosixPath

VERSION = 'ukg03-auto01/1'
SPRING = 'org.springframework.'
BEANS = {SPRING+'stereotype.'+x for x in ('Component','Service','Repository','Controller')} | {SPRING+'web.bind.annotation.RestController',SPRING+'context.annotation.Configuration'}
INJECT = {SPRING+'beans.factory.annotation.Autowired','jakarta.inject.Inject','javax.inject.Inject'}

def enrich(o, modules):
    records=[(m,r) for m,rs in modules.items() for r in rs]
    types=collections.defaultdict(list); methods=collections.defaultdict(list)
    annotations=collections.defaultdict(set); parents=collections.defaultdict(set)
    overrides=collections.defaultdict(set); members=collections.defaultdict(list)
    stats=collections.Counter();annotation_rows=collections.defaultdict(list);sql_tables=collections.defaultdict(list);sql_columns=collections.defaultdict(list)
    for _,r in records:
        if r['kind']=='A':annotation_rows[r['owner']].append(r['target'])
    for f in o.s['facts']:
        if f['kind']=='SQL_TABLE_DECLARED':sql_tables[f['symbol']].append(f)
        if f['kind']=='SQL_COLUMN_DECLARED':sql_columns[(f['owner'],f['symbol'])].append(f)
    def node(r,kind,symbol):
        return o.anchor(r['path'],r['first'],r['last'],kind,symbol,r['offset'])
    for mod,r in records:
        k=r['kind']; owner=r['owner']; target=r['target']
        if k in ('T','D'):
            n=node(r,'JAVAC_TYPE' if k=='T' else 'JAVAC_METHOD',owner)
            (types if k=='T' else methods)[owner].append(n)
        elif k=='A':annotations[owner].add(target.split('|')[0])
        elif k=='S':parents[owner].add(target)
        elif k=='O':overrides[target].add(owner)
    beans=set(x for x in types if annotations[x]&BEANS)
    constructors=collections.Counter(r['owner'].split('#',1)[0] for _,r in records if r['kind']=='D' and '#<init>(' in r['owner'])
    for _,r in records:
        k,owner,target=r['kind'],r['owner'],r['target']
        if k not in ('A','F','P','S','G','O','V'):continue
        kind={'A':'JAVA_ATTRIBUTED_ANNOTATION','F':'JAVA_FIELD_TYPE','P':'JAVA_SIGNATURE_TYPE','S':'JAVA_DIRECT_SUPERTYPE','G':'JAVA_GENERIC_SUPERTYPE','O':'JAVA_OVERRIDE_SITE','V':'JAVA_VIRTUAL_CALLSITE'}[k]
        x=node(r,kind,owner+'|'+target);stats[kind]+=1
        src=types.get(owner,[]) or methods.get(owner,[])
        if not src:
            parent=owner.rsplit('#',1)[0];src=methods.get(parent,[]) or types.get(parent,[])
        if len(src)==1:o.edge(src[0],x,'JAVA_HAS_'+kind.removeprefix('JAVA_'),'COMPILE_TIME_STATIC')
        if k=='A':
            ann,*props=target.split('|')
            if ann in BEANS or ann==SPRING+'context.annotation.Bean':
                stats['beanDefinitionsIdentified']+=1
                if len(src)==1:o.edge(src[0],x,'SPRING_BEAN_DECLARATION_CANDIDATE','CANDIDATE')
            if ann.startswith((SPRING+'security.','jakarta.annotation.security.','javax.annotation.security.')) or ann.startswith(('jakarta.validation.','javax.validation.')):
                stats['securityOrValidationAnnotations']+=1
            if ann.startswith(SPRING+'web.bind.annotation.'):stats['apiAnnotations']+=1
            if ann in {p+s for p in ('jakarta.persistence.','javax.persistence.') for s in ('Table','Column','JoinColumn','Id','EmbeddedId','IdClass','Inheritance','Query')}:
                stats['ormAnnotations']+=1
            if ann in ('jakarta.persistence.Table','javax.persistence.Table'):
                props=dict(p.split('=',1) for p in props)
                name=props.get('name'); schema=props.get('schema')
                candidates=sql_tables.get(schema+'.'+name if schema and name else name,[])
                if len(candidates)==1:o.edge(x,candidates[0]['id'],'ORM_EXPLICIT_TABLE_CANDIDATE','CANDIDATE')
                else:stats['ormTableAmbiguousOrUnmatched']+=1
            elif ann in ('jakarta.persistence.Column','javax.persistence.Column','jakarta.persistence.JoinColumn','javax.persistence.JoinColumn'):
                props=dict(p.split('=',1) for p in props); col=props.get('name')
                owner_type=owner.split('#',1)[0]
                table_annotations=[a for a in annotation_rows[owner_type] if a.split('|')[0] in ('jakarta.persistence.Table','javax.persistence.Table')] if col else []
                if len(table_annotations)==1:
                    tp=dict(p.split('=',1) for p in table_annotations[0].split('|')[1:]);table=tp.get('name','');schema=tp.get('schema');table=(schema+'.'+table) if schema else table
                    choices=sql_columns.get((table,table+'.'+col),[])
                    if len(choices)==1:o.edge(x,choices[0]['id'],'ORM_EXPLICIT_COLUMN_CANDIDATE','CANDIDATE')
                    else:stats['ormColumnAmbiguousOrUnmatched']+=1
        elif k in ('S','F','P','G'):
            t=target.split('|')[-1]; choices=types.get(t,[])
            if len(choices)==1:o.edge(x,choices[0],'JAVA_SOURCE_TYPE_REFERENCE','COMPILE_TIME_STATIC')
            if k in ('P','F') and not target.startswith('RETURN|'):members[owner].append((x,t))
        elif k=='O':
            if len(methods.get(target,[]))==1:o.edge(x,methods[target][0],'JAVA_OVERRIDES','COMPILE_TIME_STATIC')
        elif k=='V':
            choices={target}|overrides.get(target,set())
            if len(choices)>100:stats['virtualCandidateLimit']+=1;continue
            for t in sorted(choices):
                if len(methods.get(t,[]))==1:o.edge(x,methods[t][0],'JAVA_POSSIBLE_DISPATCH_TARGET','CANDIDATE')
            stats['virtualRuntimeUnverified']+=1
    def inherits(a,b):
        seen=set();todo=[a]
        while todo:
            x=todo.pop()
            if x==b:return True
            if x not in seen:seen.add(x);todo.extend(parents.get(x,()))
            if len(seen)>500:return False
        return False
    for member,values in members.items():
        parent=member.rsplit('#',1)[0]
        implicit=('#<init>(' in parent and parent.split('#',1)[0] in beans and constructors[parent.split('#',1)[0]]==1)
        if not (annotations[member]&INJECT or annotations[parent]&INJECT or implicit):continue
        for x,t in values:
            choices=sorted(b for b in beans if inherits(b,t) and len(types[b])==1)
            if len(choices)>100:stats['injectionCandidateLimit']+=1;continue
            for b in choices:o.edge(x,types[b][0],'SPRING_INJECTION_CANDIDATE','CANDIDATE')
            stats['injectionUniqueCandidate' if len(choices)==1 else 'injectionAmbiguousOrUnresolved']+=1
    return dict(stats)

def python_imports(o, read_source):
    paths={p for p,f in o.s['files'].items() if f['category']=='python'}
    names=collections.defaultdict(set);stats=collections.Counter()
    for p in paths:
        parts=PurePosixPath(p).with_suffix('').parts
        if parts[-1]=='__init__':parts=parts[:-1]
        for i in range(len(parts)):names['.'.join(parts[i:])].add(p)
    for p in sorted(paths):
        try: tree=ast.parse(read_source(p))
        except (SyntaxError,UnicodeError):stats['parseError']+=1;continue
        for n in ast.walk(tree):
            if isinstance(n,ast.Import):targets=[a.name for a in n.names]
            elif isinstance(n,ast.ImportFrom):
                if n.level:
                    parent=PurePosixPath(p).parts[:-1]
                    if n.level>len(parent):stats['unresolved']+=1;continue
                    prefix='.'.join(parent[:len(parent)-n.level+1])
                    targets=[prefix+'.'+n.module] if n.module else [prefix+'.'+a.name for a in n.names if a.name!='*']
                else:targets=[n.module or '']
            else:continue
            for t in targets:
                candidates=names.get(t,set())-{p}
                src=o.anchor(p,n.lineno,n.end_lineno or n.lineno,'PYTHON_IMPORT_SITE',t)
                if len(candidates)==1:
                    dest=o.anchor(next(iter(candidates)),1,1,'PYTHON_MODULE_CANDIDATE')
                    o.edge(src,dest,'PYTHON_IMPORT_CANDIDATE','CANDIDATE');stats['matched']+=1
                else:stats['ambiguous' if candidates else 'unresolved']+=1
    return dict(stats)

def migration_summary(o):
    facts=[f for f in o.s['facts'] if f['kind'].startswith('SQL_')]
    counts=collections.Counter(f['kind'] for f in facts)
    names=collections.Counter(f['symbol'] for f in facts if f['kind']=='SQL_TABLE_DECLARED')
    return {'ddlFacts':dict(counts),'duplicateTableNames':sum(v>1 for v in names.values()),'schemaEquivalence':'DEFERRED','renamePolicy':'EXPLICIT_DDL_ONLY','historicalDDL':'NOT_LIVE_SCHEMA'}

def validate(o):
    graph=o.integrated_snapshot()
    ids={f['id'] for f in graph['facts']}
    if len(ids)!=len(graph['facts']):raise ValueError('DUPLICATE_FACT_ID')
    if len({e['id'] for e in graph['edges']})!=len(graph['edges']):raise ValueError('DUPLICATE_EDGE_ID')
    if any(e['from'] not in ids or e['to'] not in ids for e in graph['edges']):raise ValueError('DANGLING_EDGE')
    return {'facts':len(ids),'edges':len(graph['edges'])}

def draft_manifest(o, stages, source_hash):
    # No literals, source contents, or raw symbol values leave this boundary.
    graph=o.integrated_snapshot();facts=[]
    for f in graph['facts']:
        e=f['evidence']
        facts.append({'id':f['id'],'kind':f['kind'],'symbolHash':hashlib.sha256(f.get('symbol','').encode()).hexdigest(),'evidence':{k:e[k] for k in ('path','firstLine','lastLine','commit','sha256','utf16Start') if k in e},'confidence':f.get('confidence',e.get('confidence','SOURCE_EVIDENCE')),'extractor':VERSION if f['id'] in o.nodes else e.get('extractor','engineering-graph/legacy'),'extractorVersion':VERSION if f['id'] in o.nodes else e.get('extractorVersion','1')})
    result={'schema':'ukg03-auto01-manifest/1','revision':graph['commit'],'sourceManifestHash':source_hash,'draft':True,'publicationAllowed':False,'stages':{k:v['status'] for k,v in stages.items()},'facts':facts,'edges':[{**e,'extractor':VERSION if e['id'] in o.edges else 'engineering-graph/legacy','revision':graph['commit'],'confidence':e.get('confidence','SOURCE_EVIDENCE')} for e in graph['edges']]}
    result['contentHash']=hashlib.sha256(json.dumps(result,sort_keys=True,separators=(',',':'),ensure_ascii=True).encode()).hexdigest()
    return result
