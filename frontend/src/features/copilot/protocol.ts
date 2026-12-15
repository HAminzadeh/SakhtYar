export type Scope = 'GENERAL' | 'CASE' | 'ADMIN'
export type Topic = 'GUIDE' | 'KNOWLEDGE' | 'MARKET' | 'SUMMARY' | 'PROPERTY' | 'FEASIBILITY' | 'FINANCE' | 'REGULATION' | 'CONTRACT' | 'HEALTH' | 'CONFIG'
export type Answer = { status: string; text: string; facts: {key:string;label:string;value:string;unit:string}[]; evidence:{source:string;version:string;correlationId:string;observedAt:string;description:string}[]; missingFields:string[]; links:{label:string;path:string}[]; assumptions:string[]; draft:{action:string;fields:string[];executable:false}|null }
export type CopilotEvent = {sequence:number;type:string;text:string|null;answer:Answer|null}
export type Ticket = {runId:string;conversationId:string;requestId:string;version:string}
const uuid = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i
export function validId(id: string) {return uuid.test(id)}
export function safeLink(path: string, caseId?: string) {
  return ['/help','/cases','/market','/admin/operations','/admin/ai','/admin/config'].includes(path) || Boolean(caseId && validId(caseId) && path === `/cases/${caseId}`)
}
function object(v: unknown): v is Record<string,unknown> {return typeof v==='object'&&v!==null&&!Array.isArray(v)}
function text(v:unknown,limit=4000):v is string {return typeof v==='string'&&v.length<=limit}
function strings(v:unknown):v is string[] {return Array.isArray(v)&&v.length<=32&&v.every(x=>text(x,500))}
export function checkAnswer(v:unknown):Answer {
  if(!object(v)||!text(v.status,40)||!['READY','NEEDS_INPUT','PARTIAL','UNAVAILABLE','NO_SOURCE','CANCELLED','FAILED'].includes(v.status)||!text(v.text)||!strings(v.missingFields)||!strings(v.assumptions))throw Error('COPILOT_INVALID_ANSWER')
  if(!Array.isArray(v.facts)||v.facts.length>32||!v.facts.every(x=>object(x)&&text(x.key,80)&&text(x.label,200)&&text(x.value,128)&&text(x.unit,32)))throw Error('COPILOT_INVALID_FACTS')
  if(!Array.isArray(v.evidence)||v.evidence.length>8||!v.evidence.every(x=>object(x)&&text(x.source,128)&&text(x.version,32)&&text(x.correlationId,36)&&validId(x.correlationId)&&text(x.observedAt,64)&&text(x.description,500)))throw Error('COPILOT_INVALID_EVIDENCE')
  if(!Array.isArray(v.links)||v.links.length>8||!v.links.every(x=>object(x)&&text(x.label,200)&&text(x.path,128)))throw Error('COPILOT_INVALID_LINKS')
  if(v.draft!==null&&(!object(v.draft)||v.draft.executable!==false||!text(v.draft.action,500)||!strings(v.draft.fields)))throw Error('COPILOT_INVALID_DRAFT')
  return v as Answer
}
export function validateEvents(raw:unknown,after:number):CopilotEvent[] {
  if(!Array.isArray(raw)||raw.length>4||!Number.isInteger(after)||after<0||after>4)throw Error('COPILOT_EVENT_LIMIT')
  return raw.map((v,i)=>{
    if(!object(v)||v.sequence!==after+i+1||!text(v.type,20)||!['status','answer','done','cancelled'].includes(v.type)||!(v.text===null||text(v.text,500)))throw Error('COPILOT_INVALID_EVENT')
    const answer=v.type==='answer'?checkAnswer(v.answer):null
    if(v.type!=='answer'&&v.answer!==null)throw Error('COPILOT_INVALID_EVENT')
    return {sequence:v.sequence as number,type:v.type,text:v.text as string|null,answer}
  })
}
export function parseSse(body:string,after:number):CopilotEvent[] {
  if(body.length>65536)throw Error('COPILOT_OUTPUT_LIMIT')
  const events:unknown[]=[]
  for(const block of body.replace(/\r\n/g,'\n').split('\n\n')){
    if(!block.trim()||block===': heartbeat')continue
    const lines=block.split('\n')
    if(lines.length!==3||!/^id: [1-4]$/.test(lines[0])||lines[1]!=='event: copilot'||!lines[2].startsWith('data: '))throw Error('COPILOT_INVALID_SSE')
    const event=JSON.parse(lines[2].slice(6))
    if(event?.sequence!==Number(lines[0].slice(4)))throw Error('COPILOT_CURSOR_MISMATCH')
    events.push(event)
  }
  return validateEvents(events,after)
}
export function reportText(a:Answer) {
  return ['پیش‌نویس غیررسمی ساخت‌یار — بدون تأیید حقوقی یا مالی',a.text,...a.facts.map(f=>`${f.label}: ${f.value} ${f.unit}`),...a.evidence.map(e=>`${e.source} | ${e.version} | ${e.observedAt} | ${e.correlationId}`),...a.missingFields.map(x=>`نیازمند تکمیل: ${x}`),...a.assumptions].join('\n')
}
