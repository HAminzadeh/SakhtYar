"""Single-revision UKG-03 integrated acceptance runner. No publication or database writes."""
from __future__ import annotations
import argparse, base64, collections, hashlib, io, json, os, re, shutil, subprocess, sys, tempfile, zipfile, time
from pathlib import Path, PurePosixPath
sys.path.insert(0,str(Path(__file__).resolve().parents[1]))
sys.path.insert(0,str(Path(__file__).resolve().parent))
import engineering_graph as base
import evidence_graph as ev
import phase01_analysis as auto01

HERE=Path(__file__).resolve().parent
LIMIT=400_000
JACOCO='org.jacoco:jacoco-maven-plugin:0.8.13:'
DEP='org.apache.maven.plugins:maven-dependency-plugin:3.8.1:'
HELP='org.apache.maven.plugins:maven-help-plugin:3.5.1:'

def canonical(x):return json.dumps(x,ensure_ascii=True,sort_keys=True,separators=(',',':')).encode()
def sha(x):return hashlib.sha256(x).hexdigest()
def read(path,limit=20_000_000):
    if path.stat().st_size>limit:raise ValueError('artifact size limit')
    return path.read_bytes()
def decode(s):return base64.urlsafe_b64decode(s+'='*(-len(s)%4)).decode('utf-8','strict')

def child_env():
    allowed={'PATH','SYSTEMROOT','SYSTEMDRIVE','WINDIR','COMSPEC','PATHEXT','HOME','USERPROFILE','HOMEDRIVE','HOMEPATH','APPDATA','LOCALAPPDATA','JAVA_HOME','M2_HOME','MAVEN_HOME','TEMP','TMP','TMPDIR','LANG','LC_ALL','OS','PROCESSOR_ARCHITECTURE','NUMBER_OF_PROCESSORS','USERNAME','USER','LOGNAME'}
    return {k:v for k,v in base.safe_parser_env().items() if k.upper() in allowed}

class ChildFailure(RuntimeError):
    def __init__(self,code,reason):
        super().__init__('child exit '+str(code));self.code=code;self.reason=reason

def diagnostic_code(raw):
    text=raw.lower()
    for patterns,code in [
        ((b'offline mode',b'has not been downloaded',b'cannot access central'), 'OFFLINE_CACHE_MISS'),
        ((b'pluginresolutionexception',b'could not resolve dependencies'), 'DEPENDENCY_RESOLUTION'),
        ((b'unsupported class file',b'release version 21 not supported',b'invalid target release'), 'JDK_MISMATCH'),
        ((b'compilation error',b'compilation failure'), 'COMPILATION_FAILURE'),
        ((b'there are test failures',b'assertionfailederror'), 'TEST_FAILURE')]:
        if any(p in text for p in patterns):return code
    return 'CHILD_FAILED_UNCLASSIFIED'

def run(cmd,cwd,timeout=600,env=None):
    # Only classified diagnostic codes leave this process; never raw application output.
    with tempfile.TemporaryFile() as out, tempfile.TemporaryFile() as err:
        with subprocess.Popen([str(x) for x in cmd],cwd=cwd,env=env if env is not None else child_env(),stdout=out,stderr=err,stdin=subprocess.DEVNULL) as p:
            start=time.monotonic()
            while True:
                remaining=timeout-(time.monotonic()-start)
                if remaining<=0:
                    p.kill();p.wait();raise ChildFailure(124,'CHILD_TIMEOUT')
                try:p.wait(timeout=min(15,remaining));break
                except subprocess.TimeoutExpired:print('RUNNING child elapsed='+str(int(time.monotonic()-start))+'s',flush=True)
            if p.returncode:
                def tail(f):
                    size=f.tell();f.seek(max(0,size-1000000));return f.read()
                raise ChildFailure(p.returncode,diagnostic_code(tail(out)+tail(err)))
            if out.tell()>80_000_000:raise ValueError('child output limit')
            out.seek(0);return out.read()

def tool(name):
    p=shutil.which(name+'.cmd') if os.name=='nt' and name in ('mvn','npm') else None
    p=p or shutil.which(name)
    if not p:raise ChildFailure(127,'TOOL_UNAVAILABLE_'+name.upper())
    return p

def snapshot_tree(repo,revision,dest):
    if not base.SHA.fullmatch(revision) or base.git(repo,'rev-parse',revision+'^{commit}').decode().strip()!=revision:raise ValueError('exact commit required')
    rows=base.git(repo,'ls-tree','-r','-z',revision,'--','backend','frontend','config/ukg01/maven-central.xml')
    total=0; seen=set(); manifest={}
    for row in rows.split(b'\0'):
        if not row:continue
        meta,name=row.split(b'\t',1);mode,kind,oid=meta.decode().split();p=name.decode('utf-8')
        parts=PurePosixPath(p).parts
        if mode not in ('100644','100755') or kind!='blob' or '\\' in p or ':' in p or any(x in ('.','..','') for x in p.split('/')) or p.casefold() in seen:raise ValueError('unsafe pinned build path')
        if any(x in ('target','node_modules','.env') for x in parts):raise ValueError('unexpected build or environment file')
        seen.add(p.casefold());raw=ev.pinned_blob(repo,p,oid);total+=len(raw)
        if total>150_000_000 or len(seen)>6000:raise ValueError('build snapshot limit')
        target=dest.joinpath(*parts);target.parent.mkdir(parents=True,exist_ok=True);target.write_bytes(raw);manifest[p]=sha(raw)
    return manifest

def verify_tree(dest,manifest):
    for p,digest in manifest.items():
        if not (dest/p).is_file():raise ValueError('PINNED_SOURCE_MISSING')
        if sha(read(dest/p))!=digest:raise ValueError('PINNED_SOURCE_CHANGED')

def class_tree_hash(path):
    return sha(canonical([(f.relative_to(path).as_posix(),sha(read(f,50_000_000))) for f in sorted(path.rglob('*.class'))]))

def modules(snapshot):
    return sorted(p.removesuffix('/pom.xml') for p,f in snapshot['files'].items() if f['category']=='pom' and p!='backend/pom.xml')

class Overlay:
    """Revision-bound extension of canonical facts/edges; source anchors must exist in the baseline inventory."""
    def __init__(self,snapshot):
        self.s=snapshot;self.nodes={};self.edges={};self.baseline={f['id'] for f in snapshot['facts']}
    def anchor(self,path,first,last,kind,symbol='',offset=None):
        f=self.s['files'].get(path)
        if not f or not isinstance(first,int) or not isinstance(last,int) or not 1<=first<=last<=f['lines']:raise ValueError('unbound source evidence')
        if offset is not None and (not isinstance(offset,int) or not 0<=offset<=2*base.LIMIT_BYTES):raise ValueError('invalid offset')
        if not isinstance(symbol,str) or len(symbol)>2048 or any(ord(c)<32 for c in symbol):raise ValueError('invalid symbol')
        ident=base.key(self.s['commit'],path,str(first),str(last),str(offset),kind,symbol)
        self.nodes[ident]={'id':ident,'kind':kind,'symbol':symbol,'evidence':{'path':path,'firstLine':first,'lastLine':last,'utf16Start':offset,'commit':self.s['commit'],'sha256':f['sha256']}}
        self.check();return ident
    def edge(self,a,b,kind,confidence='COMPILE_TIME_STATIC'):
        if a not in self.nodes and a not in self.baseline or b not in self.nodes and b not in self.baseline:raise ValueError('orphan edge')
        k=base.key(a,kind,b);self.edges[k]={'id':k,'from':a,'to':b,'kind':kind,'confidence':confidence};self.check()
    def check(self):
        if len(self.nodes)+len(self.edges)>LIMIT:raise ValueError('overlay limit')
    def integrated_snapshot(self):
        # An actual unified draft, not an export or a GraphCore publication. Keep the old schema intact.
        baseline_edges={e['id'] for e in self.s['edges']}
        if self.baseline.intersection(self.nodes) or baseline_edges.intersection(self.edges):raise ValueError('graph ID collision')
        return {'schema':'ukg03-integrated-draft/1','commit':self.s['commit'],'scope':'DEV','state':'DRAFT','publicationAllowed':False,'runtimeWiring':'UNVERIFIED','baselineContentHash':self.s['contentHash'],'files':self.s['files'],'facts':sorted([*self.s['facts'],*self.nodes.values()],key=lambda x:x['id']),'edges':sorted([*self.s['edges'],*self.edges.values()],key=lambda x:x['id']),'issues':self.s.get('issues',[])}
    def summary(self):
        graph=self.integrated_snapshot()
        # Hash incrementally without building a second serialized full graph in memory.
        h=hashlib.sha256();encoder=json.JSONEncoder(ensure_ascii=True,sort_keys=True,separators=(',',':'))
        for chunk in encoder.iterencode(graph):h.update(chunk.encode())
        return {'schema':graph['schema'],'baselineContentHash':self.s['contentHash'],'commit':self.s['commit'],'facts':len(graph['facts']),'edges':len(graph['edges']),'addedFacts':len(self.nodes),'addedEdges':len(self.edges),'edgeKinds':dict(collections.Counter(e['kind'] for e in self.edges.values())),'contentHash':h.hexdigest()}


def java_rows(raw,mod,spoon=False):
    rows=[];end=None
    for line in raw.decode('utf-8','strict').splitlines():
        p=line.split('\t');k=p[0]
        if k=='ERRORS':raise RuntimeError('javac attribution errors: '+str(int(p[1])))
        if k=='END':
            if end is not None:raise ValueError('duplicate trailer')
            end=[int(x) for x in p[1:]];continue
        if end is not None or k not in (('D','C','R') if spoon else ('D','C','R','T','A','F','P','S','G','O','V')) or len(p)!=(5 if spoon and k=='D' else 7):raise ValueError('invalid Java adapter row')
        rel=decode(p[1]);parts=PurePosixPath(rel).parts
        if not parts or PurePosixPath(rel).is_absolute() or '..' in parts or '\\' in rel or not rel.endswith('.java'):raise ValueError('invalid Java source path')
        row={'kind':k,'path':mod+'/src/main/java/'+rel,'first':int(p[2]),'last':int(p[3]),'owner':decode(p[4]),'target':decode(p[5]) if len(p)>5 else '', 'offset':None if spoon else int(p[6]),'status':p[6] if spoon and k!='D' else ''}
        if spoon and k!='D' and row['status'] not in ('STATIC_SOURCE_TARGET','EXTERNAL_OR_UNRESOLVED'):raise ValueError('invalid Spoon status')
        rows.append(row)
        if len(rows)>150000:raise ValueError('Java output limit')
    ndecl=sum(r['kind']=='D' for r in rows)
    if end is None or len(end)!=(4 if spoon else 2) or end[:2]!=[ndecl,len(rows)-ndecl]:raise ValueError('incomplete Java evidence')
    return rows

def merge_java(overlay,by_module,spoon=False):
    methods=collections.defaultdict(list); local=collections.defaultdict(list); pending=[]; prefix='SPOON' if spoon else 'JAVAC'
    for mod,rows in by_module.items():
        for r in rows:
            if r['kind']=='D':
                ident=overlay.anchor(r['path'],r['first'],r['last'],prefix+'_METHOD',r['owner'],r['offset']);methods[r['owner']].append(ident);local[(mod,r['owner'])].append(ident)
            elif r['kind'] in ('C','R'):pending.append((mod,r))
    stats=collections.Counter(declarations=sum(map(len,methods.values())),callSites=len(pending));call_edges=set()
    for mod,r in pending:
        src=local[(mod,r['owner'])]
        if len(src)!=1:stats['ambiguousCaller']+=1;continue
        node=overlay.anchor(r['path'],r['first'],r['last'],prefix+'_CALLSITE',r['target'],r['offset'])
        overlay.edge(src[0],node,prefix+'_DECLARES_CALLSITE')
        targets=local[(mod,r['target'])] if spoon else methods[r['target']]
        if len(targets)==1 and (not spoon or r['status']=='STATIC_SOURCE_TARGET'):
            overlay.edge(node,targets[0],prefix+('_METHOD_REFERENCE' if r['kind']=='R' else '_STATIC_TARGET'));stats['sourceTargets']+=1
            if r['kind']=='C':call_edges.add((src[0],targets[0]))
        elif len(targets)>1:stats['ambiguousTarget']+=1
        else:stats['externalOrUnresolved']+=1
    stats['callEdges']=len(call_edges)
    # Iterative SCC algorithm avoids recursion depth on real projects.
    adj=collections.defaultdict(set);rev=collections.defaultdict(set);vertices=set()
    for a,b in call_edges:adj[a].add(b);rev[b].add(a);vertices.update((a,b))
    order=[];seen=set()
    for v in sorted(vertices):
        if v in seen:continue
        todo=[(v,False)]
        while todo:
            x,done=todo.pop()
            if done:order.append(x);continue
            if x in seen:continue
            seen.add(x);todo.append((x,True));todo.extend((n,False) for n in sorted(adj[x]-seen))
    seen=set();cycles=0
    for v in reversed(order):
        if v in seen:continue
        todo=[v];seen.add(v);component=[]
        while todo:
            x=todo.pop();component.append(x)
            for n in rev[x]-seen:seen.add(n);todo.append(n)
        if len(component)>1 or v in adj[v]:cycles+=1
    stats['callCycles']=cycles
    return dict(stats)

def ts_merge(overlay,data):
    all_ts={p for p,f in overlay.s['files'].items() if f['category']=='ts'}
    expected={p for p in all_ts if not p.endswith('.d.ts')}
    if set(data['covered'])!=expected or data['errors']!=0:raise ValueError('TypeScript typecheck or source coverage incomplete')
    if len(data['rows'])>150000:raise ValueError('TS row limit')
    def anchor(s):
        if s['path'] not in all_ts:raise ValueError('TS path outside inventory')
        return overlay.anchor(s['path'],s['first'],s['last'],'TS_SEMANTIC_SITE',offset=s['offset'])
    for row in data['rows']:
        if row['kind'] not in ('TS_STATIC_CALL','TS_RESOLVED_MODULE','TS_SYMBOL_REFERENCE'):raise ValueError('unknown TS edge')
        overlay.edge(anchor(row['from']),anchor(row['to']),row['kind'])
    routes=collections.defaultdict(list)
    for r in base.route_candidates(overlay.s)['routes']:routes[(r['method'],ev.shape(r['path']))].append(r['fact'])
    api_stats=collections.Counter()
    for call in data.get('apiCalls',[]):
        from_=call['from']; choices=routes[(call['method'],ev.shape(call['route']))]
        if len(choices)==1:overlay.edge(anchor(from_),choices[0],'TS_API_ROUTE_SHAPE_CANDIDATE','CANDIDATE');api_stats['matched']+=1
        elif choices:api_stats['ambiguous']+=1
        else:api_stats['unmatched']+=1
    return {**{k:v for k,v in data.items() if k not in ('rows','covered','apiCalls')},'apiRouteCandidates':dict(api_stats)}

def pom_tree(raw,dependency_json):
    summary=ev.effective_pom_summary(raw); tree=json.loads(dependency_json);count=0;versions=collections.defaultdict(set);cycle_candidates=0
    def walk(n,depth=0,ancestors=()):
        nonlocal count,cycle_candidates
        count+=1
        if count>50000 or depth>100:raise ValueError('dependency tree limit')
        coords=[n.get(k) for k in ('groupId','artifactId','version')]
        if any(not isinstance(v,str) or not v or '${' in v for v in coords):raise ValueError('unresolved tree coordinate')
        key=tuple(coords[:2]);versions[key].add(coords[2])
        if key in ancestors:cycle_candidates+=1
        for c in n.get('children',[]):walk(c,depth+1,(*ancestors,key))
    walk(tree)
    if summary['unresolvedCoordinates'] or summary['projects']!=1:raise ValueError('effective model incomplete')
    summary.update({'dependencyNodes':count,'resolvedVersionDivergences':sum(len(v)>1 for v in versions.values()),'coordinateCycleCandidates':cycle_candidates,'treeSha256':sha(dependency_json),'provenance':'LOCAL_PINNED_MAVEN_RUN'});return summary

def merge_maven(overlay,mod,raw,dependency_json):
    summary=pom_tree(raw,dependency_json);path=mod+'/pom.xml';last=overlay.s['files'][path]['lines']
    def visit(n,parent=None):
        coord=':'.join(str(n.get(k,'')) for k in ('groupId','artifactId','type','classifier','version','scope'))
        ident=overlay.anchor(path,1,last,'MAVEN_RESOLVED_COORDINATE',coord)
        if parent:overlay.edge(parent,ident,'MAVEN_EFFECTIVE_DEPENDS_ON','BUILD_RESOLVED')
        for c in n.get('children',[]):visit(c,ident)
    visit(json.loads(dependency_json));return summary

def merge_coverage(overlay,mod,raw):
    summary=ev.jacoco_summary(raw); root=ev.xml_report(re.sub(rb'<!DOCTYPE report PUBLIC "-//JACOCO//DTD Report 1\.[01]//EN" "report\.dtd">',b'',raw,count=1))
    matched=0;missed=0;covered=0;unmapped=0;method_links=0;branches_missed=0;branches_covered=0
    methods=collections.defaultdict(list)
    for n in overlay.nodes.values():
        if n['kind']=='JAVAC_METHOD':methods[n['evidence']['path']].append(n)
    for pkg in root.findall('package'):
        for src in pkg.findall('sourcefile'):
            path=mod+'/src/main/java/'+(pkg.attrib['name']+'/' if pkg.attrib['name'] else '')+src.attrib['name']
            if path not in overlay.s['files']:unmapped+=1;continue
            for row in src.findall('line'):
                line=int(row.attrib['nr']);mi=int(row.attrib['mi']);ci=int(row.attrib['ci']);mb=int(row.attrib.get('mb',0));cb=int(row.attrib.get('cb',0))
                if min(mi,ci,mb,cb)<0:raise ValueError('negative coverage count')
                ident=overlay.anchor(path,line,line,'JACOCO_LINE',f'mi={mi};ci={ci};mb={mb};cb={cb}');matched+=1;missed+=mi;covered+=ci;branches_missed+=mb;branches_covered+=cb
                owners=[n for n in methods[path] if n['evidence']['firstLine']<=line<=n['evidence']['lastLine']]
                if len(owners)==1:overlay.edge(ident,owners[0]['id'],'JACOCO_METHOD_LINE','TEST_COVERAGE_LINE_MATCH');method_links+=1
    return {**summary,'mappedLines':matched,'methodLineLinks':method_links,'unmappedSourceFiles':unmapped,'coveredInstructions':covered,'missedInstructions':missed,'missedBranches':branches_missed,'coveredBranches':branches_covered,'provenance':'LOCAL_PINNED_TEST_RUN'}

# Catalogue only. No user-data rows, DDL, migrations or database writes.
PG_SQL="""BEGIN ISOLATION LEVEL REPEATABLE READ READ ONLY;
SET LOCAL statement_timeout = '15s';
SET LOCAL search_path = pg_catalog;
SELECT json_build_object('readonly',current_setting('transaction_read_only'),
 'serverVersion',current_setting('server_version_num'),
 'primary',NOT pg_is_in_recovery(),
 'roleSafe',NOT EXISTS(SELECT 1 FROM pg_roles WHERE rolname=current_user AND (rolsuper OR rolcreaterole OR rolcreatedb OR rolreplication OR rolbypassrls)),
 'canWrite',EXISTS(SELECT 1 FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace WHERE n.nspname=:'schema' AND c.relkind IN ('r','p') AND (has_table_privilege(c.oid,'INSERT,UPDATE,DELETE,TRUNCATE') OR has_schema_privilege(n.oid,'CREATE'))),
 'tables',COALESCE((SELECT json_agg(json_build_object('name',c.relname,'columns',(SELECT COALESCE(json_agg(a.attname ORDER BY a.attnum),'[]'::json) FROM pg_attribute a WHERE a.attrelid=c.oid AND a.attnum>0 AND NOT a.attisdropped)) ORDER BY c.relname) FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace WHERE n.nspname=:'schema' AND c.relkind IN ('r','p')),'[]'::json),
 'indexes',COALESCE((SELECT json_agg(json_build_array(t.relname,i.relname) ORDER BY t.relname,i.relname) FROM pg_index ix JOIN pg_class t ON t.oid=ix.indrelid JOIN pg_class i ON i.oid=ix.indexrelid JOIN pg_namespace n ON n.oid=t.relnamespace WHERE n.nspname=:'schema'),'[]'::json),
 'columnMetadata',COALESCE((SELECT json_agg(json_build_array(c.relname,a.attname,format_type(a.atttypid,a.atttypmod),a.attnotnull) ORDER BY c.relname,a.attnum) FROM pg_attribute a JOIN pg_class c ON c.oid=a.attrelid JOIN pg_namespace n ON n.oid=c.relnamespace WHERE n.nspname=:'schema' AND c.relkind IN ('r','p') AND a.attnum>0 AND NOT a.attisdropped),'[]'::json),
 'foreignKeys',COALESCE((SELECT json_agg(json_build_array(c.relname,nt.nspname,t.relname) ORDER BY c.relname,nt.nspname,t.relname) FROM pg_constraint k JOIN pg_class c ON c.oid=k.conrelid JOIN pg_namespace n ON n.oid=c.relnamespace JOIN pg_class t ON t.oid=k.confrelid JOIN pg_namespace nt ON nt.oid=t.relnamespace WHERE k.contype='f' AND n.nspname=:'schema'),'[]'::json));
ROLLBACK;
"""
def reconcile(overlay,data,schema):
    if data['readonly']!='on' or not data['roleSafe'] or data['canWrite'] or not data['tables']:raise ValueError('read-only limited role and nonempty catalog required')
    tables={r['name']:set(r['columns']) for r in data['tables']}; fk={tuple(x) for x in data['foreignKeys']};indexes={tuple(x) for x in data.get('indexes',[])};counts=collections.Counter()
    def name(s):
        parts=s.split('.')
        if len(parts)==1:return parts[0]
        if len(parts)==2 and parts[0]==schema:return parts[1]
        return None
    for f in overlay.s['facts']:
        k=f['kind']; e=f['evidence'];ok=False
        if k=='SQL_TABLE_DECLARED':ok=name(f['symbol']) in tables
        elif k=='SQL_COLUMN_DECLARED':
            table=name(f['owner']);col=f['symbol'].rsplit('.',1)[-1];ok=table in tables and col in tables[table]
        elif k=='SQL_REFERENCE_DECLARED':ok=(name(f['symbol']),schema,name(f['target'])) in fk
        elif k=='SQL_INDEX_DECLARED':ok=(name(f['target']),name(f['symbol'])) in indexes
        else:continue
        counts[k+('_MATCH' if ok else '_UNMATCHED')]+=1
        if ok:
            dest=overlay.anchor(e['path'],e['firstLine'],e['lastLine'],'POSTGRES_CATALOG_MATCH',f['symbol']);overlay.edge(f['id'],dest,'POSTGRES_NAME_MATCH','CATALOG_NAME_ONLY')
    # Reuse uniquely linked JPA names; do not infer implicit mappings or schemas.
    fact_by_id={f['id']:f for f in overlay.s['facts']}
    for link in list(overlay.edges.values()):
        if link['kind']!='JPA_TABLE_NAME_CANDIDATE':continue
        table=fact_by_id.get(link['to']);src=overlay.nodes.get(link['from'])
        if not table or not src:continue
        ok=name(table['symbol']) in tables;counts['JPA_EXPLICIT_TABLE_'+('MATCH' if ok else 'UNMATCHED')]+=1
        if ok:overlay.edge(link['from'],link['to'],'JPA_POSTGRES_TABLE_NAME_MATCH','CATALOG_NAME_ONLY')
    return {'counts':dict(counts),'liveTables':len(tables),'liveForeignKeys':len(fk),'liveIndexes':len(indexes),'catalogHash':sha(canonical(data)), 'scope':'DDL_SUBSET_NAME_MATCH_NOT_MIGRATION_EQUIVALENCE'}

def postgres(args,overlay,work):
    if not args.db_name or not args.db_user or not args.db_port:raise ValueError('explicit dev database settings required')
    if not re.fullmatch(r'[A-Za-z_][A-Za-z0-9_]*',args.db_schema) or not re.fullmatch(r'[A-Za-z_][A-Za-z0-9_]*',args.db_name) or not re.fullmatch(r'[A-Za-z_][A-Za-z0-9_]*',args.db_user):raise ValueError('invalid identifiers')
    if not 1<=args.db_port<=65535 or not args.confirm_dev_database:raise ValueError('explicit isolated DEV database confirmation required')
    sql=work/'catalog.sql';sql.write_text(PG_SQL,encoding='utf-8')
    env=child_env();env['PGCONNECT_TIMEOUT']='5';env['PGOPTIONS']='-c default_transaction_read_only=on'
    # Existing OS pgpass may be used; never read it or accept a password argument.
    raw=run([tool('psql'),'-X','-w','-qAt','--set','ON_ERROR_STOP=1','--set','schema='+args.db_schema,'-h','127.0.0.1','-p',args.db_port,'-d',args.db_name,'-U',args.db_user,'-f',sql],work,60,env)
    return reconcile(overlay,json.loads(raw),args.db_schema)

class Runner:
    def __init__(self,args,root,work):self.a=args;self.root=root;self.work=work;self.stages={};self.overlay=None;self.step=None
    def stage(self,name,fn):
        print('START '+name,flush=True);self.step=None
        saved=(dict(self.overlay.nodes),dict(self.overlay.edges)) if self.overlay else None
        try: result=fn();self.stages[name]={'status':'PASS','evidence':result};print('PASS '+name,flush=True);return result
        except Exception as exc:
            if saved is not None:self.overlay.nodes,self.overlay.edges=saved
            # Exception text may include paths or secret values. Only report type and known sanitized child result.
            self.stages[name]={'status':'BLOCKED','errorType':type(exc).__name__,'step':self.step,'reasonCode':exc.reason if isinstance(exc,ChildFailure) else (str(exc) if re.fullmatch(r'[A-Z_]{4,80}',str(exc)) else 'INVARIANT_OR_UNCLASSIFIED'),'exitCode':int(str(exc).split()[-1]) if isinstance(exc,RuntimeError) and re.fullmatch(r'child exit [0-9]+',str(exc)) else None};print('BLOCKED '+name+' '+str(self.step)+' '+self.stages[name]['reasonCode'],flush=True);return None
    def blocked(self,name,why):self.stages[name]={'status':'NOT_RUN','reason':why}
    def maven(self,pom,*goals):
        cmd=[tool('mvn'),'-B','-ntp','-s',self.work/'config/ukg01/maven-central.xml','-gs',self.work/'config/ukg01/maven-central.xml','-Dmaven.repo.local='+str(self.a.maven_repo),'-f',pom]
        if not self.a.allow_downloads:cmd+=['-o']
        return run(cmd+list(goals),self.work,1800)
    def build(self,mods,overlay):
        w=self.work;a=self.a; tool_dir=w/'semantic-tool';shutil.copytree(HERE.parent/'semantic-tool',tool_dir,ignore=shutil.ignore_patterns('target','*.backup','*.ukg03-backup'))
        self.step='semantic-tool-fixture';self.maven(tool_dir/'pom.xml','test',DEP+'build-classpath','-Dmdep.outputFile='+str(w/'tool-cp.txt'))
        tool_cp=os.pathsep.join([str(tool_dir/'target/classes'),read(w/'tool-cp.txt').decode().strip()])
        self.step='reactor-install';self.maven(w/'backend/pom.xml','-DskipTests','install')
        spoon_rows={};javac_rows={};maven={};classpaths={}
        for i,mod in enumerate(mods):
            print('MODULE '+str(i+1)+'/'+str(len(mods))+' '+mod,flush=True)
            pom=w/mod/'pom.xml'; folder=w/'evidence'/str(i);folder.mkdir(parents=True)
            effective=folder/'effective.xml';tree=folder/'tree.json';cp=folder/'cp.txt'
            self.step=mod+':effective-model-and-classpath';self.maven(pom,HELP+'effective-pom','-Doutput='+str(effective),DEP+'tree','-DoutputType=json','-DoutputFile='+str(tree),DEP+'build-classpath','-DincludeScope=compile','-Dmdep.outputFile='+str(cp))
            maven[mod]=merge_maven(overlay,mod,read(effective),read(tree))
            self.step=mod+':active-profiles';profile=folder/'profiles.txt'
            self.maven(pom,HELP+'active-profiles','-Doutput='+str(profile))
            if not profile.is_file():raise ValueError('MAVEN_PROFILE_REPORT_MISSING')
            maven[mod]['activeProfileReportHash']=sha(read(profile))
            maven[mod]['generatedJavaCount']=sum(1 for _ in (w/mod/'target/generated-sources').rglob('*.java'))
            entries=read(cp).decode().strip().split(os.pathsep) if cp.exists() and read(cp).strip() else []
            entries=[Path(p) for p in entries]
            if (w/mod/'target/classes').is_dir():entries.append(w/mod/'target/classes')
            if not all(p.is_absolute() and p.exists() and (p.resolve().is_relative_to(a.maven_repo) or p.resolve().is_relative_to(w)) for p in entries):raise ValueError('classpath not confined to pinned workspace/cache')
            # Classpath bytes recorded (directories limited to workspace; build outputs are not source truth).
            hashes=[]
            for p in entries:
                if p.is_file():
                    with p.open('rb') as stream:hashes.append(hashlib.file_digest(stream,'sha256').hexdigest())
                else:
                    hashes.append(sha(canonical([(f.relative_to(p).as_posix(),sha(read(f,50_000_000))) for f in sorted(p.rglob('*.class'))])))
            classpaths[mod]=sha(canonical(hashes));cp_lines=folder/'cp-lines.txt';cp_lines.write_text('\n'.join(map(str,entries))+'\n',encoding='utf-8')
            src=w/mod/'src/main/java'
            if src.is_dir() and any(src.rglob('*.java')):
                self.step=mod+':spoon';spoon_rows[mod]=java_rows(run([tool('java'),'-Xmx2g','-cp',tool_cp,'ukg03.SemanticEvidence',src,cp_lines],w),mod,True)
                self.step=mod+':javac';javac_rows[mod]=java_rows(run([tool('java'),'-Xmx2g',HERE/'JavaAttribution.java',src,cp_lines],w),mod)
        self.step='integrate-java'
        spoon_stats=merge_java(overlay,spoon_rows,True);javac_stats=merge_java(overlay,javac_rows)
        if not spoon_stats['declarations'] or not javac_stats['declarations'] or not mods or len(classpaths)!=len(mods):raise ValueError('incomplete semantic declarations or module inventory')
        return {'modules':len(mods),'classpathHashes':classpaths,'effectiveMaven':maven,'spoon':spoon_stats,'javac':javac_stats,'attributedExtensions':auto01.enrich(overlay,javac_rows)}
    def typescript(self,overlay):
        cmd=[tool('npm'),'ci','--ignore-scripts','--no-audit','--no-fund']
        if not self.a.allow_downloads:cmd+=['--offline']
        self.step='npm-ci';npm_env=child_env()
        for k,name in [('NPM_CONFIG_USERCONFIG','npm-user.conf'),('NPM_CONFIG_GLOBALCONFIG','npm-global.conf')]:
            path=self.work/name;path.write_text('',encoding='utf-8');npm_env[k]=str(path)
        run(cmd,self.work/'frontend',1800,npm_env)
        self.step='typescript-typecheck'
        return ts_merge(overlay,json.loads(run([tool('node'),'--max-old-space-size=2048',HERE/'typescript-semantic.cjs',self.work],self.work,600)))
    def coverage(self,mods,overlay):
        self.step='jacoco-reactor-test';class_before={m:class_tree_hash(self.work/m/'target/classes') for m in mods};self.maven(self.work/'backend/pom.xml',JACOCO+'prepare-agent','test',JACOCO+'report')
        rows={};tests=0;skips=0
        for mod in mods:
            reports=self.work/mod/'target/surefire-reports'; count=0
            for p in sorted(reports.glob('TEST-*.xml')):
                root=ev.xml_report(read(p));n=int(root.get('tests','0'));skipped=int(root.get('skipped','0'))
                if min(n,skipped)<0 or skipped>n or int(root.get('failures','0')) or int(root.get('errors','0')):raise ValueError('invalid or failing tests')
                count+=n-skipped;tests+=n-skipped;skips+=skipped
            report=self.work/mod/'target/site/jacoco/jacoco.xml'
            if (self.work/mod/'src/test/java').is_dir() and (count==0 or not report.is_file()):raise ValueError('missing module test or coverage evidence')
            if report.is_file():
                actual=class_tree_hash(self.work/mod/'target/classes')
                if actual!=class_before[mod]:raise ValueError('COVERAGE_CLASS_BYTES_CHANGED')
                rows[mod]={**merge_coverage(overlay,mod,read(report)),'classTreeHash':actual,'reportSha256':sha(read(report))}
        if not tests or not rows or not sum(x['coveredInstructions'] for x in rows.values()):raise ValueError('no executed test coverage')
        return {'executedTests':tests,'skippedTests':skips,'modules':rows}

def make_report(stages,overlay,commit,manifest):
    required=('baseline','candidateLinks','pinnedWorkspace','javaMaven','typescript','jacoco','postgres','integrity')
    blockers=[k for k in (*required,*(['sourceExtensions'] if 'sourceExtensions' in stages else [])) if stages.get(k,{}).get('status')!='PASS']
    # Static and partial catalog evidence cannot authorize publication. Explicit review remains mandatory.
    return {'schema':'ukg03-finalization-report/1','toolHashes':{p.name:sha(read(p)) for p in (HERE/'complete.py',HERE/'phase01_analysis.py',HERE/'JavaAttribution.java',HERE/'typescript-semantic.cjs',HERE.parent/'semantic-tool/src/main/java/ukg03/SemanticEvidence.java')},'commit':commit,'sourceManifestHash':sha(canonical(manifest)),'stages':stages,'graph':overlay.summary() if overlay else None,'technicalGate':'PARTIAL_NO_GO' if blockers else 'EVIDENCE_COLLECTED_REVIEW_REQUIRED','blockers':blockers,'gate':'PARTIAL_NO_GO','publicationAllowed':False,'remainingAcceptance':['runtime dispatch/DI/security mapping and graph precision','migration equivalence, historical DDL and JPA review','coverage adequacy and test-to-code limitations','human expert approval and authorized publishing implementation']}

def main():
    p=argparse.ArgumentParser(description=__doc__);p.add_argument('--repo',type=Path,required=True);p.add_argument('--commit',required=True);p.add_argument('--work-parent',type=Path,required=True);p.add_argument('--report',type=Path,required=True);p.add_argument('--maven-repo',type=Path);p.add_argument('--execute-build',action='store_true');p.add_argument('--run-tests',action='store_true');p.add_argument('--allow-downloads',action='store_true');p.add_argument('--confirm-isolated-dev',action='store_true');p.add_argument('--confirm-dev-database',action='store_true');p.add_argument('--db-name');p.add_argument('--db-user');p.add_argument('--db-port',type=int);p.add_argument('--db-schema',default='public');p.add_argument('--engineering-manifest',type=Path);a=p.parse_args()
    root=a.repo.resolve();parent=a.work_parent.resolve();report=a.report.absolute()
    if parent.is_relative_to(root) or not parent.is_dir() or report.exists() or report.resolve().is_relative_to(root) or not report.parent.is_dir():p.error('new report and private work parent outside repo required')
    if a.engineering_manifest and (a.engineering_manifest.exists() or a.engineering_manifest.resolve().is_relative_to(root) or not a.engineering_manifest.parent.is_dir() or a.engineering_manifest.resolve()==report.resolve()):p.error('new private manifest path required')
    if a.execute_build and (not a.confirm_isolated_dev or not a.maven_repo or not a.maven_repo.is_dir()):p.error('build requires isolated dev confirmation and dedicated existing Maven cache')
    if a.run_tests and not a.execute_build:p.error('test requires build')
    if a.maven_repo:
        a.maven_repo=a.maven_repo.resolve()
        if a.maven_repo.is_relative_to(root):p.error('cache must be outside repository')
    if not base.SHA.fullmatch(a.commit):p.error('full commit SHA required')
    state=lambda:(base.git(root,'rev-parse','HEAD'),base.git(root,'ls-files','--stage','-z'),base.git(root,'status','--porcelain=v1','-z'))
    before=state();overlay=None;manifest={}
    with tempfile.TemporaryDirectory(prefix='ukg03-final-',dir=parent) as tmp:
        work=Path(tmp);r=Runner(a,root,work)
        # baseline syntax TS adapter requires trusted installed repo compiler; the semantic stage installs its own pinned lockfile tree.
        snap=r.stage('baseline',lambda:base.extract(root,a.commit,False))
        if snap:
            overlay=Overlay(snap);r.overlay=overlay;r.stages['baseline']['evidence']={'files':len(snap['files']),'facts':len(snap['facts']),'edges':len(snap['edges']),'issues':len(snap['issues']),'hash':snap['contentHash'],'typescriptSyntax':'NOT_RUN; separate typecheck stage'}
            # Integrate existing structural candidates, keeping confidence explicit.
            r.stage('candidateLinks',lambda:merge_candidates(overlay,root,a.commit))
            r.stage('sourceExtensions',lambda:{'python':auto01.python_imports(overlay,lambda path:base.git(root,'show',a.commit+':'+path).decode('utf-8-sig')),'migration':auto01.migration_summary(overlay)})
            manifest=r.stage('pinnedWorkspace',lambda:snapshot_tree(root,a.commit,work)) or {}
            if manifest:r.stages['pinnedWorkspace']['evidence']={'files':len(manifest),'hash':sha(canonical(manifest))}
            mods=modules(snap)
            if manifest and a.execute_build:
                java_ok=r.stage('javaMaven',lambda:r.build(mods,overlay));r.stage('typescript',lambda:r.typescript(overlay))
                if a.run_tests and java_ok:r.stage('jacoco',lambda:r.coverage(mods,overlay))
                else:r.blocked('jacoco','javaMaven blocked' if not java_ok else 'explicit isolated test authorization required')
            else:
                for name in ('javaMaven','typescript','jacoco'):r.blocked(name,'build not authorized or snapshot unavailable')
            if a.confirm_dev_database:r.stage('postgres',lambda:postgres(a,overlay,work))
            else:r.blocked('postgres','explicit local DEV read-only database parameters required')
            def integrity():
                r.step='pinned-source-hashes'
                if not manifest:raise ValueError('NO_SOURCE_MANIFEST')
                verify_tree(work,manifest)
                r.step='git-state'
                if state()!=before:raise ValueError('GIT_STATE_CHANGED')
                r.step='graph-id-and-edge-integrity'
                auto01.validate(overlay)
                return {'sourceUnchanged':True,'gitStateUnchanged':True}
            r.stage('integrity',integrity)
        result=make_report(r.stages,overlay,a.commit,manifest)
        if a.engineering_manifest and overlay and r.stages.get('integrity',{}).get('status')=='PASS':
            draft=auto01.draft_manifest(overlay,r.stages,result['sourceManifestHash'])
            with a.engineering_manifest.open('x',encoding='utf-8') as out:json.dump(draft,out,sort_keys=True,separators=(',',':'))
            result['engineeringManifestHash']=draft['contentHash']
        with report.open('x',encoding='utf-8') as out:json.dump(result,out,indent=2,sort_keys=True)
        print(json.dumps({'gate':result['gate'],'technicalGate':result['technicalGate'],'publicationAllowed':False,'blockers':result['blockers'],'reportSha256':sha(read(report))},sort_keys=True))
        return 2 if result['blockers'] else 0

def merge_candidates(overlay,root,commit):
    # Pure baseline links, plus actual JPA annotation names. No unverified route promotion.
    tables=ev.entity_tables(root,commit,{f['evidence']['path'] for f in overlay.s['facts'] if f['kind']=='ENTITY_CANDIDATE'})
    result=ev.candidate_links(overlay.s,(),tables)
    for link in result['links']:
        def endpoint(role):
            if role in link:return link[role]
            e=link[('source' if role=='from' else 'target')+'Evidence'];p=link[role+'File'];return overlay.anchor(p,e.get('firstLine',1),e.get('lastLine',overlay.s['files'][p]['lines']),'STRUCTURAL_CANDIDATE_SITE')
        overlay.edge(endpoint('from'),endpoint('to'),link['kind'],'CANDIDATE')
    return {'links':len(result['links']),'ambiguous':result['ambiguous'],'unmatched':result['unmatched']}

if __name__=='__main__':sys.exit(main())
