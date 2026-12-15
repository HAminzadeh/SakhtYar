// Evidence verification only. It never runs tests, signs production evidence, or deploys.
import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';
import {pathToFileURL} from 'node:url';

export const REQUIRED=Object.freeze(['BUILD','MIGRATION_RUNTIME','ACL_ISOLATION','MODEL_EGRESS','HUMAN_APPROVAL','COST_BUDGET','EVALUATION','SCA','SECRET_SCAN','RESTORE','ROLLBACK_STOP']);
const HEX=/^[0-9a-f]{64}$/;const SHA=/^[0-9a-f]{40}$/;const RUN=/^[a-zA-Z0-9_-]{1,100}$/;
const MAX=256*1024,AGE=24*60*60*1000;
const fail=code=>{throw new Error(code);};
function strictPath(root,relative){
  if(typeof relative!=='string'||!/^ai12-evidence\/[a-zA-Z0-9_-]{1,100}\.json$/.test(relative))fail('PATH_DENIED');
  const base=path.resolve(root);let cur=base;
  if(fs.realpathSync(base)!==base)fail('ROOT_SYMLINK');
  for(const segment of relative.split('/')){cur=path.join(cur,segment);if(fs.lstatSync(cur).isSymbolicLink())fail('SYMLINK_DENIED');}
  if(!fs.statSync(cur).isFile()||fs.statSync(cur).size>MAX)fail('ARTIFACT_SIZE');
  return fs.readFileSync(cur);
}
function readJson(file){const s=fs.statSync(file);if(!s.isFile()||s.size>MAX*16)fail('JSON_FILE_SIZE');return JSON.parse(fs.readFileSync(file,'utf8'));}
function validKey(key){return typeof key==='string'&&/^[a-f0-9]{64}$/.test(key);}
// Fixed ordered canonical representation. The signature is NOT itself a proof of test execution.
export function canonical(manifest){
  if(!manifest||!SHA.test(manifest.commit)||!RUN.test(manifest.runId)||!Number.isSafeInteger(manifest.issuedAtMs)||!Array.isArray(manifest.gates)||manifest.gates.length!==REQUIRED.length)fail('MANIFEST_INVALID');
  const byId=new Map();for(const g of manifest.gates){
    if(!g||!REQUIRED.includes(g.id)||byId.has(g.id)||g.status!=='PASS'||!HEX.test(g.sha256)||g.path!==`ai12-evidence/${g.id}.json`)fail('GATE_INVALID');byId.set(g.id,g);
  }
  return JSON.stringify([1,manifest.commit,manifest.runId,manifest.issuedAtMs,REQUIRED.map(id=>[id,byId.get(id).status,byId.get(id).path,byId.get(id).sha256])]);
}
export function validateEvidence({manifest,root,expectedSha,secret,nowMs=Date.now()}={}){
  try{
    if(!validKey(secret)||!SHA.test(expectedSha??'')||!Number.isSafeInteger(nowMs))fail('TRUST_CONFIG_REQUIRED');
    if(!manifest||manifest.commit!==expectedSha||manifest.version!==1||!HEX.test(manifest.signature??''))fail('IDENTITY_INVALID');
    const bytes=canonical(manifest);if(manifest.issuedAtMs>nowMs||nowMs-manifest.issuedAtMs>AGE)fail('EVIDENCE_STALE');
    const calculated=crypto.createHmac('sha256',Buffer.from(secret,'hex')).update(bytes).digest();
    if(!crypto.timingSafeEqual(calculated,Buffer.from(manifest.signature,'hex')))fail('SIGNATURE_INVALID');
    for(const g of manifest.gates){
      const artifact=strictPath(root,g.path);if(crypto.createHash('sha256').update(artifact).digest('hex')!==g.sha256)fail('ARTIFACT_HASH_MISMATCH');
      const row=JSON.parse(artifact.toString('utf8'));
      if(row.version!==1||row.id!==g.id||row.commit!==expectedSha||row.runId!==manifest.runId||row.status!=='PASS'||row.failures!==0||row.skipped!==0||row.unresolvedCritical!==0||row.unresolvedHigh!==0||!['TEST','SOURCE'].includes(row.scope)||!Number.isSafeInteger(row.executed)||row.executed<1||!Number.isSafeInteger(row.completedAtMs)||row.completedAtMs>manifest.issuedAtMs||manifest.issuedAtMs-row.completedAtMs>AGE)fail('ARTIFACT_NOT_PASS');
    }
    return {valid:true,reason:'SIGNED_GATE_ARTIFACTS_VALID'};
  }catch(e){return {valid:false,reason:/^[A-Z_]{1,80}$/.test(e?.message??'')?e.message:'INVALID_OR_UNAVAILABLE_EVIDENCE'};}
}
export async function evaluate({manifest,root,expectedSha,secret,businessReport,businessAttestation,businessSecret,nowMs=Date.now()}={}){
  const evidence=validateEvidence({manifest,root,expectedSha,secret,nowMs});
  if(!evidence.valid)return {decision:'NO_GO',reason:evidence.reason};
  if(!businessReport||!businessAttestation||!businessSecret||businessSecret===secret)return {decision:'NO_GO',reason:'INDEPENDENT_BUSINESS_EVIDENCE_REQUIRED'};
  try{
    const {validate}=await import('../../tests/phase06/release_gate.mjs');
    const {verifyReleaseArtifacts}=await import('../../tests/phase06/proof_verifier.mjs');
    // Existing validators must actually accept the business report and its signed artifact proof.
    const structural=validate(businessReport);
    if(structural?.accepted!==true||structural?.sourceCommit!==expectedSha||structural?.passed!==24||structural?.total!==24)return {decision:'NO_GO',reason:'BUSINESS_STRUCTURE_NOT_ACCEPTED'};
    const proof=await verifyReleaseArtifacts(businessReport,{root,attestation:businessAttestation,secret:businessSecret,expectedSha,nowMs});
    if(proof?.verified!==true||proof?.artifactCount!==96)return {decision:'NO_GO',reason:'BUSINESS_PROOF_NOT_ACCEPTED'};
    return {decision:'EVIDENCE_ACCEPTED',reason:'MANUAL_RELEASE_AUTHORIZATION_STILL_REQUIRED',commit:expectedSha};
  }catch{return {decision:'NO_GO',reason:'BUSINESS_VERIFIER_ERROR'};}
}
if(process.argv[1]&&pathToFileURL(path.resolve(process.argv[1])).href===import.meta.url){
  // Keys from trusted CI environment only; never from CLI or evidence files.
  try{const [root,expectedSha,manifestFile,reportFile,attestationFile]=process.argv.slice(2);if(!root||!expectedSha||!manifestFile||!reportFile||!attestationFile)fail('ARGUMENTS_REQUIRED');
    const result=await evaluate({root,expectedSha,manifest:readJson(manifestFile),businessReport:readJson(reportFile),businessAttestation:readJson(attestationFile),secret:process.env.AI12_RELEASE_HMAC,businessSecret:process.env.PHASE06_EVIDENCE_HMAC});
    console.log(JSON.stringify(result));process.exitCode=result.decision==='EVIDENCE_ACCEPTED'?0:2;
  }catch{console.log(JSON.stringify({decision:'NO_GO',reason:'EVIDENCE_UNAVAILABLE'}));process.exitCode=2;}
}
