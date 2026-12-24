import argparse, json, os, shutil, subprocess, sys, tempfile
from pathlib import Path

def main():
    p=argparse.ArgumentParser(); p.add_argument('--apply',action='store_true'); a=p.parse_args()
    if not a.apply: p.error('--apply required')
    root=Path(__file__).resolve().parents[2]; results={}
    def run(name,cmd,timeout):
        print('RUN '+name,flush=True)
        try:
            r=subprocess.run(cmd,cwd=root,timeout=timeout)
            results[name]='PASS' if r.returncode==0 else 'FAIL'
        except (OSError,subprocess.TimeoutExpired): results[name]='BLOCKED'
        except KeyboardInterrupt: results[name]='INTERRUPTED'
        print(name+': '+results[name],flush=True)
    mvn=shutil.which('mvn.cmd') or shutil.which('mvn')
    if mvn: run('backend_unit_tests',[mvn,'-B','-gs',str(root/'config/ukg01/maven-central.xml'),'-s',str(root/'config/ukg01/maven-central.xml'),'-f','backend/pom.xml','-pl','modules/config,modules/quality','-am','-Dtest=GraphConnectivityTest,GraphObservationControllerTest,KnowledgeDatabaseAdminControllerTest','-Dsurefire.failIfNoSpecifiedTests=false','test'],1800)
    else: results['backend_unit_tests']='BLOCKED'
    results['backend_live_graph']='NOT_RUN'
    run('neo4j_recovery',[sys.executable,'-B',str(root/'scripts/ukg/ukg01_graph_recovery.py'),'--apply'],1800)
    run('regression',[sys.executable,'-B','-m','unittest','discover','-s','tests/ukg','-v'],300)
    results['postgres_synthetic']='PREVIOUS_PASS_USER_EVIDENCE'; results['postgres_real_archive']='NOT_RUN'
    report={'scope':'SELECTED_WORKSTREAMS','results':results,'overall':'PARTIAL_NO_GO'}
    path=Path(tempfile.gettempdir())/'SakhtYar-UKG01-selected-results.json'; path.write_text(json.dumps(report,indent=2)); print(json.dumps(report,indent=2)); print('REPORT='+str(path))
    return 0 if all(results[x]=='PASS' for x in ('backend_unit_tests','neo4j_recovery','regression')) else 2
if __name__=='__main__': sys.exit(main())
