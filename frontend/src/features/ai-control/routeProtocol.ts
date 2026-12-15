export type Config = {agentCode:string;primaryProviderId:string|null;primaryModelId:string|null;fallbackProviderId:string|null;fallbackModelId:string|null;canaryProviderId:string|null;canaryModelId:string|null;canaryWeightPercent:number;routingStrategy:string;timeoutSeconds:number;maxRetries:number;requireJson:boolean;requireTools:boolean;requireVision:boolean;localOnly:boolean;maxCostPerRequest:string|null;maxLatencyMs:number|null;enabled:boolean}
export type Stamp={routeId:string|null;revision:number}
export type Snapshot={stamp:Stamp;config:Config|null}
export type Preview={before:Snapshot;proposed:Config;receipt:{expiresAt:number;signature:string};action:'CHANGE'|'UNDO'}
export const emptyConfig=(agentCode:string):Config=>({agentCode,primaryProviderId:null,primaryModelId:null,fallbackProviderId:null,fallbackModelId:null,canaryProviderId:null,canaryModelId:null,canaryWeightPercent:0,routingStrategy:'PRIMARY_FALLBACK',timeoutSeconds:90,maxRetries:1,requireJson:false,requireTools:false,requireVision:false,localOnly:true,maxCostPerRequest:null,maxLatencyMs:null,enabled:false})
export function routeStamp(row:Record<string,unknown>|undefined):Stamp {if(!row)return {routeId:null,revision:0};const n=Number(row.revision);if(typeof row.id!=='string'||!Number.isSafeInteger(n)||n<1)throw Error('INVALID_REVISION');return {routeId:row.id,revision:n}}
export function routeConfig(row:Record<string,unknown>):Config {
 const c=emptyConfig(String(row.agent_code).toUpperCase());
 for(const [k,v] of [['primaryProviderId','primary_provider_id'],['primaryModelId','primary_model_id'],['fallbackProviderId','fallback_provider_id'],['fallbackModelId','fallback_model_id'],['canaryProviderId','canary_provider_id'],['canaryModelId','canary_model_id']] as const)c[k]=row[v]==null?null:String(row[v]);
 for(const [k,v] of [['canaryWeightPercent','canary_weight_percent'],['timeoutSeconds','timeout_seconds'],['maxRetries','max_retries']] as const)c[k]=Number(row[v]);
 for(const [k,v] of [['requireJson','require_json'],['requireTools','require_tools'],['requireVision','require_vision'],['localOnly','local_only'],['enabled','enabled']] as const)c[k]=row[v]===true;
 c.routingStrategy=String(row.routing_strategy);c.maxCostPerRequest=row.max_cost_per_request==null?null:String(row.max_cost_per_request);c.maxLatencyMs=row.max_latency_ms==null?null:Number(row.max_latency_ms);return c;
}
export function canApply(p:Preview|null,confirmed:boolean,now:number):boolean{return !!p&&confirmed&&Number.isSafeInteger(p.receipt.expiresAt)&&p.receipt.expiresAt>Math.floor(now/1000)&&/^[a-f0-9]{64}$/.test(p.receipt.signature)}
export function changedFields(before:Config|null,after:Config){return (Object.keys(after) as (keyof Config)[]).filter(k=>before===null||before[k]!==after[k]).map(k=>({field:k,before:before?.[k]??null,after:after[k]}))}
export function applyBody(p:Preview){return {expected:p.before.stamp,config:p.proposed,receipt:p.receipt,confirmed:true,action:p.action}}
