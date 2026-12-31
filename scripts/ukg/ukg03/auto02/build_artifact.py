"""Build and optionally launch a verified local engineering artifact, never an IDE target."""
from __future__ import annotations
import argparse, hashlib, json, shutil, subprocess, sys, time, uuid, zipfile, re
from pathlib import Path

REQUIRED=('baseline','candidateLinks','sourceExtensions','pinnedWorkspace','javaMaven','typescript','jacoco','integrity')
def sha(path):
    with path.open('rb') as f:return hashlib.file_digest(f,'sha256').hexdigest()
def run(args,cwd,allow=()):
    with subprocess.Popen([str(x) for x in args],cwd=cwd) as proc:
        start=time.monotonic()
        while True:
            try:code=proc.wait(timeout=15);break
            except subprocess.TimeoutExpired:print('RUNNING elapsed='+str(int(time.monotonic()-start))+'s',flush=True)
    if code and code not in allow:raise SystemExit(code)
    return code

def verify_jar(jar,params):
    prefix='BOOT-INF/classes/META-INF/'
    with zipfile.ZipFile(jar) as z:
        names=z.namelist()
        for name in (prefix+'ukg/auto02.manifest',prefix+'build-info.properties','META-INF/MANIFEST.MF'):
            if names.count(name)!=1:raise ValueError('JAR_ENTRY_MISSING_OR_DUPLICATE')
        if z.getinfo(prefix+'ukg/auto02.manifest').file_size>100_000_000:raise ValueError('MANIFEST_LIMIT')
        raw=z.read(prefix+'ukg/auto02.manifest')
        if hashlib.sha256(raw).hexdigest()!=params['manifestSha256']:raise ValueError('JAR_MANIFEST_HASH')
        header=raw.split(b'\n',1)[0].decode('ascii').split('\t')
        if len(header)!=5 or header[:3]!=['UKG03-AUTO03-MANIFEST/2',params['revision'],params['buildId']] or header[4]!='COMPLETE_DRAFT':
            raise ValueError('JAR_MANIFEST_PROVENANCE')
        if z.getinfo(prefix+'build-info.properties').file_size>16384:raise ValueError('BUILD_INFO_LIMIT')
        props={}
        for line in z.read(prefix+'build-info.properties').decode('utf-8').splitlines():
            if '=' in line and not line.startswith('#'):
                k,v=line.split('=',1)
                if k in props:raise ValueError('DUPLICATE_BUILD_PROPERTY')
                props[k]=v
        for key,value in [('build.sourceCommit',params['revision']),('build.ukgBuildId',params['buildId']),('build.ukgManifestSha256',params['manifestSha256'])]:
            if props.get(key)!=value:raise ValueError('JAR_BUILD_INFO_MISMATCH')
        if 'Start-Class:' not in z.read('META-INF/MANIFEST.MF').decode('utf-8'):raise ValueError('NOT_BOOT_JAR')

def main():
    p=argparse.ArgumentParser(description=__doc__)
    for name in ('repo','private','maven-repo'):p.add_argument('--'+name,type=Path,required=True)
    p.add_argument('--confirm-isolated-dev',action='store_true');p.add_argument('--allow-downloads',action='store_true')
    p.add_argument('--launch',action='store_true');p.add_argument('--reuse-receipt',type=Path);p.add_argument('--allow-neo4j-schema',action='store_true');p.add_argument('--approval',type=Path);p.add_argument('--approval-public-key',type=Path)
    a=p.parse_args()
    root=a.repo.resolve();private=a.private.resolve();cache=a.maven_repo.resolve()
    if not a.confirm_isolated_dev or any(x.is_relative_to(root) or not x.is_dir() for x in (private,cache)):p.error('isolated dev confirmation and private existing directories required')
    if a.allow_neo4j_schema and not a.launch:p.error('schema opt-in requires launch')
    if bool(a.approval)!=bool(a.approval_public_key) or (a.approval and not a.launch):p.error('approval and public key require launch')
    if a.approval and any(x.resolve().is_relative_to(root) or not x.is_file() for x in (a.approval,a.approval_public_key)):p.error('private approval and public key files required')
    def git(*args):return subprocess.check_output(['git','-C',str(root),*args]).decode().strip()
    if git('status','--porcelain'):p.error('clean, committed revision required')
    head=git('rev-parse','HEAD')
    if not re.fullmatch('[a-f0-9]{40,64}',head):p.error('invalid revision')
    def unchanged():
        if git('rev-parse','HEAD')!=head or git('status','--porcelain'):raise SystemExit('SOURCE_CHANGED')
    def launch(jar,params,receipt):
        unchanged();verify_jar(jar,params)
        if sha(jar)!=receipt['jarSha256']:raise SystemExit('JAR_CHANGED')
        java=shutil.which('java.exe') or shutil.which('java')
        if not java:raise SystemExit('JAVA_NOT_FOUND')
        approval_args=[]
        if a.approval:
            approval_args=['-Dapp.ukg.auto04.local-publication-enabled=true','-Dapp.ukg.auto04.approval-file='+str(a.approval.resolve()),'-Dapp.ukg.auto04.approval-public-key='+str(a.approval_public_key.resolve())]
        run([java,*approval_args,'-Dapp.ukg.auto02.enabled=true','-Dapp.ukg.auto03.enabled=true',
             '-Dapp.ukg.auto03.allow-schema='+str(a.allow_neo4j_schema).lower(),
             '-Dapp.ukg.auto02.dev-root='+str(root),'-jar',jar,'--spring.profiles.active=local'],root)
    if a.reuse_receipt:
        if not a.launch:p.error('reuse requires launch')
        path=a.reuse_receipt.resolve()
        if not path.is_relative_to(private) or path.name!='artifact.json' or path.stat().st_size>16384:p.error('private artifact receipt required')
        receipt=json.loads(path.read_bytes());work=path.parent
        if receipt.get('schema')!='ukg03-local-artifact/1' or receipt.get('revision')!=head:raise SystemExit('ARTIFACT_REVISION_MISMATCH')
        jar=(work/receipt['jar']).resolve()
        report=work/'acceptance.json'
        if not jar.is_relative_to(work) or sha(report)!=receipt['acceptanceSha256']:raise SystemExit('ARTIFACT_EVIDENCE_CHANGED')
        result=json.loads(report.read_bytes())
        if result.get('commit')!=head or any(result.get('stages',{}).get(k,{}).get('status')!='PASS' for k in REQUIRED):raise SystemExit('SOURCE_EVIDENCE_BLOCKED')
        launch(jar,receipt,receipt);return
    work=private/('auto04-build-'+uuid.uuid4().hex);work.mkdir()
    raw=work/'evidence.json';report=work/'acceptance.json';resources=work/'resources'
    script=root/'scripts/ukg/ukg03/finalization/complete.py'
    cmd=[sys.executable,'-u','-B',script,'--repo',root,'--commit',head,'--work-parent',work,'--report',report,'--engineering-manifest',raw,'--maven-repo',cache,'--execute-build','--run-tests','--confirm-isolated-dev']
    if a.allow_downloads:cmd+=['--allow-downloads']
    print('START isolated source evidence (PostgreSQL runtime catalog deferred)',flush=True);run(cmd,root,allow=(2,))
    result=json.loads(report.read_bytes())
    blocked=[k for k in REQUIRED if result.get('stages',{}).get(k,{}).get('status')!='PASS']
    if result.get('commit')!=head or blocked or not raw.is_file():
        print('SOURCE_EVIDENCE_BLOCKED '+json.dumps({k:{f:result.get('stages',{}).get(k,{}).get(f) for f in ('status','step','exitCode','errorType')} for k in blocked}),flush=True)
        raise SystemExit(2)
    run([sys.executable,'-u','-B',Path(__file__).with_name('prepare_manifest.py'),'--repo',root,'--input',raw,'--output-dir',resources],root)
    params=json.loads((resources/'build-parameters.json').read_bytes());unchanged()
    # Export from the pinned revision without touching the actual repository/IDE target.
    sys.path.insert(0,str(script.parent));import complete
    pinned=work/'package';pinned.mkdir()
    source=complete.snapshot_tree(root,head,pinned)
    mvn=shutil.which('mvn.cmd') or shutil.which('mvn')
    if not mvn:raise SystemExit('MAVEN_NOT_FOUND')
    settings=pinned/'config/ukg01/maven-central.xml'
    cmd=[mvn,'-B','-ntp','-s',settings,'-gs',settings,'-f',pinned/'backend/pom.xml','-Dmaven.repo.local='+str(cache)]
    if not a.allow_downloads:cmd+=['-o']
    print('START pinned artifact build',flush=True)
    run(cmd+['-pl','app','-am','-Pukg-auto02-manifest','-DskipTests','-Dsakhtyar.source-commit='+head,'-Dsakhtyar.ukg-build-id='+params['buildId'],'-Dsakhtyar.ukg-manifest-sha256='+params['manifestSha256'],'-Dsakhtyar.ukg-manifest-dir='+str(resources),'clean','package'],pinned)
    complete.verify_tree(pinned,source);unchanged()
    jars=[]
    for jar in (pinned/'backend/app/target').glob('*.jar'):
        with zipfile.ZipFile(jar) as z:
            if 'BOOT-INF/classes/META-INF/build-info.properties' in z.namelist():jars.append(jar)
    if len(jars)!=1:raise SystemExit('EXECUTABLE_JAR_NOT_UNIQUE')
    jar=jars[0];verify_jar(jar,params)
    receipt={**params,'schema':'ukg03-local-artifact/1','jar':jar.relative_to(work).as_posix(),'jarSha256':sha(jar),'acceptanceSha256':sha(report),'publicationAllowed':False}
    with (work/'artifact.json').open('x',encoding='utf-8') as f:json.dump(receipt,f,indent=2)
    print('BUILD_DRAFT_ARTIFACT=PASS; receipt='+str(work/'artifact.json'),flush=True)
    if a.launch:launch(jar,params,receipt)
if __name__=='__main__':main()
