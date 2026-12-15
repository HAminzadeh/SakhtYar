const assert=require('node:assert/strict');const p=require(process.argv[2]);let n=0;
function test(name,fn){fn();n++;console.log('[PASS] '+name)}
const base=p.emptyConfig('PERSIAN');const stamp={routeId:'route-1',revision:7};const next={...base,timeoutSeconds:42};const preview={before:{stamp,config:base},proposed:next,receipt:{expiresAt:200,signature:'a'.repeat(64)},action:'CHANGE'};
test('new routes disabled and local only',()=>{assert.equal(base.enabled,false);assert.equal(base.localOnly,true)});
test('new route stamp',()=>assert.deepEqual(p.routeStamp(undefined),{routeId:null,revision:0}));
test('existing stamp',()=>assert.deepEqual(p.routeStamp({id:'route-1',revision:7}),stamp));
test('unsafe integer revision refused',()=>assert.throws(()=>p.routeStamp({id:'route-1',revision:'9007199254740993'})));
test('missing stamp refused',()=>assert.throws(()=>p.routeStamp({id:'route-1'})));
test('zero stamp on persisted route refused',()=>assert.throws(()=>p.routeStamp({id:'route-1',revision:0})));
test('review diff exact field',()=>assert.deepEqual(p.changedFields(base,next),[{field:'timeoutSeconds',before:90,after:42}]));
test('confirmation required',()=>assert.equal(p.canApply(preview,false,100000),false));
test('receipt expiry enforced',()=>assert.equal(p.canApply(preview,true,200000),false));
test('malformed receipt refused',()=>assert.equal(p.canApply({...preview,receipt:{expiresAt:200,signature:'unsafe'}},true,100000),false));
test('review receipt accepted before expiry',()=>assert.equal(p.canApply(preview,true,100000),true));
test('apply body uses reviewed config and stamp',()=>assert.deepEqual(p.applyBody(preview),{expected:stamp,config:next,receipt:preview.receipt,confirmed:true,action:'CHANGE'}));
test('undo preserves exact reviewed action',()=>assert.equal(p.applyBody({...preview,action:'UNDO'}).action,'UNDO'));
test('decimal cost not converted into float',()=>assert.equal(p.routeConfig({agent_code:'persian',max_cost_per_request:'999999999999.999999'}).maxCostPerRequest,'999999999999.999999'));
console.log('AI11_FRONTEND_PROTOCOL passed='+n);assert.equal(n,14);
