"""Authenticated read-only AUTO-04 smoke check and explicit local approval preparation."""
from __future__ import annotations
import argparse, datetime, getpass, hashlib, json, os, re, time, urllib.request, urllib.error, urllib.parse
from pathlib import Path
BASE='/api/v1/admin/operations/engineering'
REV=re.compile(r'[a-f0-9]{40,64}')
HASH=re.compile(r'[a-f0-9]{64}')
REVIEW=('isolatedNeo4jRollback','redisContention','postgresReadOnly','runtimeDispatchAndSecurityReview',
        'migrationAndJpaReview','coverageAdequacy','browserAndAuthorization','expertApproval')
class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self,*args,**kwargs):return None
def check(ok,code):
    if not ok:raise ValueError(code)
def digest(raw):return hashlib.sha256(raw).hexdigest()
def load(path):
    with path.open('rb') as f:raw=f.read(1_000_001)
    check(len(raw)<=1_000_000,'REPORT_LIMIT')
    return json.loads(raw),digest(raw)
def fetch(port,token,route,params=None):
    url='http://127.0.0.1:'+str(port)+BASE+route
    if params:url+='?'+urllib.parse.urlencode(params)
    req=urllib.request.Request(url,headers={'Accept':'application/json','Authorization':'Bearer '+token} if token else {'Accept':'application/json'})
    opener=urllib.request.build_opener(urllib.request.ProxyHandler({}),NoRedirect())
    with opener.open(req,timeout=10) as r:
        check(r.headers.get_content_type()=='application/json','JSON_REQUIRED')
        raw=r.read(2_000_001);check(len(raw)<=2_000_000,'RESPONSE_LIMIT')
        return json.loads(raw)
def version(status,revision):
    check(status.get('manifestState')=='VERIFIED' and status.get('manifestRevision')==revision,'MANIFEST_NOT_VERIFIED')
    check(status.get('persistenceState')=='ACTIVE' and status.get('persistenceEnabled') is True,'NEO4J_NOT_ACTIVE')
    check(status.get('sync',{}).get('state')=='SUCCEEDED' and status.get('stale') is False and status.get('sourceChanged') is False,'SYNC_NOT_FRESH')
    check(status.get('publicationAllowed') is False,'GLOBAL_PUBLICATION_POLICY')
    check(status.get('localPublicationAllowed') is False,'DISABLE_LOCAL_APPROVAL_FOR_ACCEPTANCE')
    check(isinstance(status.get('catalogFacts'),int) and status['catalogFacts']>0,'CATALOG_NOT_OBSERVED')
    v=status['snapshots']['current']
    check(v['revision']==revision and all(HASH.fullmatch(v[k]) for k in ('snapshot','contentHash','schemaHash')) and v['nodes']>0 and v['edges']>0,'SNAPSHOT_INVALID')
    return {k:v[k] for k in ('revision','snapshot','contentHash','schemaHash','nodes','edges')}
def smoke(port,token,revision,wait):
    try:fetch(port,None,'/status')
    except urllib.error.HTTPError as e:check(e.code in (401,403),'UNAUTHENTICATED_UNEXPECTED')
    else:raise ValueError('UNAUTHENTICATED_ACCESS')
    end=time.monotonic()+wait
    while True:
        status=fetch(port,token,'/status')
        try:v=version(status,revision);break
        except ValueError as e:
            if time.monotonic()>=end:raise
            print('WAIT '+str(e)+' reason='+str(status.get('manifestReason','UNKNOWN'))+' sync='+str(status.get('sync',{}).get('reason','UNKNOWN')),flush=True)
            time.sleep(10)
    ident=v['snapshot'];params={'snapshot':ident}
    check(fetch(port,token,'/snapshots')['current']['snapshot']==ident,'SNAPSHOT_READBACK')
    page=fetch(port,token,'/facts',{**params,'size':10,'category':'SYMBOL'})
    check(page['version']['snapshot']==ident and page['stale'] is False and 0<len(page['items'])<=10,'FACTS_READBACK')
    fact=next((x for x in page['items'] if x.get('evidence')),None)
    check(fact is not None and HASH.fullmatch(fact['id']),'SOURCE_EVIDENCE_MISSING')
    ev=fetch(port,token,'/evidence',{**params,'id':fact['id']})
    check(ev['version']['snapshot']==ident and ev['stale'] is False and ev['items']==[fact],'EVIDENCE_READBACK')
    impact=fetch(port,token,'/impact',{**params,'id':fact['id'],'depth':1,'limit':10})
    check(impact['version']['snapshot']==ident and impact['stale'] is False and 0<len(impact['paths'])<=10,'IMPACT_READBACK')
    ctx=fetch(port,token,'/agent/context',{**params,'id':fact['id'],'depth':1,'limit':10,'scope':'local'})
    check(ctx['impact']['version']['snapshot']==ident and ctx['impact']['stale'] is False and ctx['mutationAllowed'] is False and ctx['publicationAllowed'] is False and ctx['localPublicationAllowed'] is False,'AGENT_READBACK')
    again=fetch(port,token,'/status')
    check(version(again,revision)==v and again['processId']==status['processId'],'SNAPSHOT_CHANGED')
    return {'schema':'ukg03-auto04-smoke/1','status':'PASS','observedAt':int(time.time()),'processId':status['processId'],
            'version':v,'catalogFacts':status['catalogFacts'],'checks':['manifest','durableSync','catalog','unauthenticatedDenied','snapshots','facts','evidence','impact','agentContext'],
            'fullOperationalAcceptance':False,'publicationAllowed':False}
def prepare(first,second,review,now):
    a,ha=first;b,hb=second;r,hr=review
    for x in (a,b):
        check(x.get('schema')=='ukg03-auto04-smoke/1' and x.get('status')=='PASS' and x.get('publicationAllowed') is False
              and set(x.get('checks',[]))=={'manifest','durableSync','catalog','unauthenticatedDenied','snapshots','facts','evidence','impact','agentContext'}
              and 0<=now-x['observedAt']<=86400,'SMOKE_RECEIPT_INVALID')
    check(a['processId']!=b['processId'] and a['observedAt']<b['observedAt'] and a['version']==b['version'] and ha!=hb,'RESTART_READBACK_REQUIRED')
    v=b['version']
    check(REV.fullmatch(v['revision']) and all(HASH.fullmatch(v[k]) for k in ('snapshot','contentHash','schemaHash')),'VERSION_INVALID')
    check(r.get('schema')=='ukg03-auto04-expert-review/1' and r.get('version')==v,'REVIEW_WRONG_VERSION')
    for k in REVIEW:
        item=r.get('checks',{}).get(k,{})
        check(item.get('status')=='PASS' and isinstance(item.get('evidenceSha256'),str) and HASH.fullmatch(item['evidenceSha256']),'REVIEW_REQUIRED_'+k)
    return '\t'.join(['UKG03-LOCAL-APPROVAL/1',v['revision'],v['snapshot'],v['contentHash'],v['schemaHash'],ha,hb,hr,str(now),str(now+86400)])+'\n'
def main():
    p=argparse.ArgumentParser(description=__doc__);sub=p.add_subparsers(dest='mode',required=True)
    s=sub.add_parser('smoke');s.add_argument('--port',type=int,required=True);s.add_argument('--revision',required=True);s.add_argument('--wait',type=int,default=300);s.add_argument('--report',type=Path,required=True)
    q=sub.add_parser('prepare-approval')
    for name in ('first','second','review','statement'):q.add_argument('--'+name,type=Path,required=True)
    a=p.parse_args()
    if a.mode=='smoke':
        check(1<=a.port<=65535 and REV.fullmatch(a.revision) and 0<=a.wait<=1800,'INVALID_INPUT')
        check(not a.report.exists(),'REPORT_EXISTS')
        token=os.environ.get('SAKHTYAR_UKG_ACCEPTANCE_TOKEN') or getpass.getpass('Existing authorized local access token: ')
        check(bool(token) and '\r' not in token and '\n' not in token,'TOKEN_REQUIRED')
        report=smoke(a.port,token,a.revision,a.wait)
        with a.report.open('x',encoding='utf-8') as f:json.dump(report,f,indent=2)
        print('SMOKE=PASS; fullOperationalAcceptance=NOT_RUN; reportSha256='+load(a.report)[1])
    else:
        review=load(a.review)
        # Evidence files are explicitly selected by the operator and digest-checked;
        # their adequacy/content remains a human-review decision.
        parent=a.review.resolve().parent
        for k in REVIEW:
            item=review[0].get('checks',{}).get(k,{})
            rel=item.get('evidenceFile')
            check(isinstance(rel,str) and not Path(rel).is_absolute(),'REVIEW_EVIDENCE_FILE_'+k)
            file=(parent/rel).resolve()
            check(file.is_relative_to(parent) and file.is_file() and file.stat().st_size<=100_000_000,'REVIEW_EVIDENCE_PATH_'+k)
            with file.open('rb') as f:actual=hashlib.file_digest(f,'sha256').hexdigest()
            check(actual==item.get('evidenceSha256'),'REVIEW_EVIDENCE_HASH_'+k)
        statement=prepare(load(a.first),load(a.second),review,int(time.time()))
        with a.statement.open('x',encoding='ascii',newline='\n') as f:f.write(statement)
        print('STATEMENT_READY; requires independent expert review and explicit offline signature')
if __name__=='__main__':main()
