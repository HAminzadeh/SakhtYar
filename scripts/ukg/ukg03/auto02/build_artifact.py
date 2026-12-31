"""Build/CI-only orchestration; requires isolated environment, no operational PostgreSQL."""
import argparse, json, shutil, subprocess, sys, uuid
from pathlib import Path
def run(args,cwd,allow=()):
    code=subprocess.run([str(x) for x in args],cwd=cwd).returncode
    if code and code not in allow:raise SystemExit(code)
    return code
def main():
    p=argparse.ArgumentParser(description=__doc__);p.add_argument('--repo',type=Path,required=True);p.add_argument('--private',type=Path,required=True);p.add_argument('--maven-repo',type=Path,required=True);p.add_argument('--confirm-isolated-dev',action='store_true');p.add_argument('--allow-downloads',action='store_true');a=p.parse_args()
    root=a.repo.resolve();private=a.private.resolve();cache=a.maven_repo.resolve()
    if not a.confirm_isolated_dev or private.is_relative_to(root) or cache.is_relative_to(root) or not private.is_dir() or not cache.is_dir():p.error('isolated dev confirmation and private existing directories required')
    def git(*args):return subprocess.check_output(['git','-C',str(root),*args]).decode().strip()
    if git('status','--porcelain'):p.error('clean, committed revision required')
    head=git('rev-parse','HEAD');work=private/('auto02-build-'+uuid.uuid4().hex);work.mkdir()
    raw=work/'evidence.json';report=work/'acceptance.json';resources=work/'resources'
    script=root/'scripts/ukg/ukg03/finalization/complete.py'
    cmd=[sys.executable,'-u','-B',script,'--repo',root,'--commit',head,'--work-parent',work,'--report',report,'--engineering-manifest',raw,'--maven-repo',cache,'--execute-build','--run-tests','--confirm-isolated-dev']
    if a.allow_downloads:cmd+=['--allow-downloads']
    print('START isolated source evidence (PostgreSQL deliberately deferred)',flush=True);run(cmd,root,allow=(2,))
    if not raw.is_file():raise SystemExit('INTEGRITY_BLOCKED; no draft manifest')
    run([sys.executable,'-u','-B',Path(__file__).with_name('prepare_manifest.py'),'--repo',root,'--input',raw,'--output-dir',resources],root)
    params=json.loads((resources/'build-parameters.json').read_text())
    if git('rev-parse','HEAD')!=head or git('status','--porcelain'):raise SystemExit('SOURCE_CHANGED')
    mvn=shutil.which('mvn.cmd') or shutil.which('mvn')
    if not mvn:raise SystemExit('MAVEN_NOT_FOUND')
    settings=root/'config/ukg01/maven-central.xml'
    cmd=[mvn,'-B','-ntp','-s',settings,'-gs',settings,'-f',root/'backend/pom.xml','-Dmaven.repo.local='+str(cache)]
    if not a.allow_downloads:cmd+=['-o']
    print('START artifact build (tests previously executed in isolated evidence run)',flush=True)
    run(cmd+['-Pukg-auto02-manifest','-DskipTests','-Dsakhtyar.source-commit='+head,'-Dsakhtyar.ukg-build-id='+params['buildId'],'-Dsakhtyar.ukg-manifest-sha256='+params['manifestSha256'],'-Dsakhtyar.ukg-manifest-dir='+str(resources),'clean','package'],root)
    if git('rev-parse','HEAD')!=head or git('status','--porcelain'):raise SystemExit('SOURCE_CHANGED')
    print('BUILD_DRAFT_ARTIFACT=PASS; publicationAllowed=false',flush=True)
if __name__=='__main__':main()
