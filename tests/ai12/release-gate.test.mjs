import {test} from 'node:test';import assert from 'node:assert/strict';
import fs from 'node:fs';import os from 'node:os';import path from 'node:path';import crypto from 'node:crypto';
import {REQUIRED,canonical,validateEvidence,evaluate} from '../../scripts/testing/ai12_release_gate.mjs';
const secret='a'.repeat(64),commit='b'.repeat(40),nowMs=1760000000000;
function fixture(t){const root=fs.mkdtempSync(path.join(os.tmpdir(),'ai12-fixture-'));t.after(()=>fs.rmSync(root,{recursive:true,force:true}));fs.mkdirSync(path.join(root,'ai12-evidence'));const manifest={version:1,commit,runId:'synthetic-run',issuedAtMs:nowMs,gates:[]};
 for(const id of REQUIRED){const rel=`ai12-evidence/${id}.json`;const row={version:1,id,commit,runId:manifest.runId,status:'PASS',failures:0,skipped:0,unresolvedCritical:0,unresolvedHigh:0,scope:'TEST',executed:1,completedAtMs:nowMs};const body=JSON.stringify(row);fs.writeFileSync(path.join(root,rel),body);manifest.gates.push({id,status:'PASS',path:rel,sha256:crypto.createHash('sha256').update(body).digest('hex')});}
 const sign=()=>manifest.signature=crypto.createHmac('sha256',Buffer.from(secret,'hex')).update(canonical(manifest)).digest('hex');sign();const opts={manifest,root,expectedSha:commit,secret,nowMs};return {manifest,root,opts,sign};}
test('valid synthetic signed gate metadata, not release approval',t=>assert.equal(validateEvidence(fixture(t).opts).valid,true));
test('missing trusted key denied',t=>assert.equal(validateEvidence({...fixture(t).opts,secret:null}).valid,false));
test('wrong source SHA denied',t=>assert.equal(validateEvidence({...fixture(t).opts,expectedSha:'c'.repeat(40)}).valid,false));
test('wrong signature denied',t=>assert.equal(validateEvidence({...fixture(t).opts,secret:'d'.repeat(64)}).valid,false));
test('expired evidence denied',t=>assert.equal(validateEvidence({...fixture(t).opts,nowMs:nowMs+86400001}).valid,false));
test('future evidence denied',t=>assert.equal(validateEvidence({...fixture(t).opts,nowMs:nowMs-1}).valid,false));
test('missing gate denied',t=>{const f=fixture(t);f.manifest.gates.pop();assert.equal(validateEvidence(f.opts).valid,false);});
test('duplicate gate denied',t=>{const f=fixture(t);f.manifest.gates[1]=f.manifest.gates[0];assert.equal(validateEvidence(f.opts).valid,false);});
test('NOT_RUN denied',t=>{const f=fixture(t);f.manifest.gates[0].status='NOT_RUN';assert.equal(validateEvidence(f.opts).valid,false);});
test('tampered artifact denied',t=>{const f=fixture(t);fs.appendFileSync(path.join(f.root,f.manifest.gates[0].path),' ');assert.equal(validateEvidence(f.opts).valid,false);});
test('signed failure still denied',t=>{const f=fixture(t);const g=f.manifest.gates[0],file=path.join(f.root,g.path);const row=JSON.parse(fs.readFileSync(file,'utf8'));row.skipped=1;const body=JSON.stringify(row);fs.writeFileSync(file,body);g.sha256=crypto.createHash('sha256').update(body).digest('hex');f.sign();assert.equal(validateEvidence(f.opts).valid,false);});
test('path traversal denied',t=>{const f=fixture(t);f.manifest.gates[0].path='../evil.json';assert.equal(validateEvidence(f.opts).valid,false);});
test('missing business evidence NO_GO',async t=>assert.equal((await evaluate(fixture(t).opts)).decision,'NO_GO'));
test('same signing secret cannot replace independent evidence',async t=>assert.equal((await evaluate({...fixture(t).opts,businessReport:{},businessAttestation:{},businessSecret:secret})).decision,'NO_GO'));
