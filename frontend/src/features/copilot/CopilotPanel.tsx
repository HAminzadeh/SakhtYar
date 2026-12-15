import { useEffect, useRef, useState } from 'react'
import { Link } from 'react-router-dom'
import { api, ApiError } from '../../api/client'
import { useAuth } from '../../auth/AuthProvider'
import { parseSse, validateEvents, validId, safeLink, reportText } from './protocol'
import type { Scope, Topic, Answer, Ticket, CopilotEvent } from './protocol'
import './copilot.css'
const base='/api/v1/agents/copilot'
const labels:Record<Topic,string>={GUIDE:'راهنمای مشارکت در ساخت',KNOWLEDGE:'پرسش تخصصی و دانش',MARKET:'فرصت و سازنده',SUMMARY:'خلاصه پرونده',PROPERTY:'اطلاعات ملک',FEASIBILITY:'امکان‌سنجی',FINANCE:'تحلیل مالی',REGULATION:'ضوابط',CONTRACT:'قرارداد',HEALTH:'وضعیت هوش مصنوعی',CONFIG:'راهنمای تنظیمات'}
const statusLabels:Record<string,string>={READY:'آماده',NEEDS_INPUT:'نیاز به اطلاعات',PARTIAL:'ناقص',UNAVAILABLE:'در دسترس نیست',NO_SOURCE:'بدون منبع مجاز',CANCELLED:'لغو شد',FAILED:'ناموفق'}
type Cap={enabled:boolean;topics:Topic[];modelInvoked:boolean;writeEnabled:boolean}
type Entry={id:string;question:string;answer:Answer}
export function CopilotPanel({scope,caseId}:{scope:Scope;caseId?:string}){
  const {user,hasPermission}=useAuth()
  if(!user||user.role==='TESTER'||!hasPermission('AGENT_USE')||(scope==='CASE'&&(!caseId||!validId(caseId)||!hasPermission('CASE_READ')))||(scope==='ADMIN'&&(user.role!=='ADMIN'||(!hasPermission('AI_MANAGE')&&!hasPermission('OPERATIONS_READ')))))return null
  return <ScopedCopilot key={`${user.id}:${user.role}:${[...user.permissions].sort().join(',')}:${scope}:${caseId??''}`} scope={scope} caseId={caseId}/>
}
function ScopedCopilot({scope,caseId}:{scope:Scope;caseId?:string}){
  const query=`scope=${scope}${caseId?`&caseId=${encodeURIComponent(caseId)}`:''}`
  const [cap,setCap]=useState<Cap|null>(null),[topic,setTopic]=useState<Topic|null>(null),[question,setQuestion]=useState(''),[history,setHistory]=useState<Entry[]>([])
  const [busy,setBusy]=useState(false),[status,setStatus]=useState(''),[error,setError]=useState(''),[preview,setPreview]=useState<Answer|null>(null),[ack,setAck]=useState(false)
  const [conversation,setConversation]=useState(()=>crypto.randomUUID())
  const current=useRef<AbortController|null>(null),run=useRef<Ticket|null>(null),ids=useRef(new Set<string>()),active=useRef(true),generation=useRef(0)
  const input=useRef<HTMLTextAreaElement>(null),dialog=useRef<HTMLDialogElement>(null),previewButton=useRef<HTMLButtonElement|null>(null)
  const clearRemote=async(id:string)=>{try{await api<void>(`${base}/runs/${id}?${query}`,{method:'DELETE'})}catch{/* expiration or revoked authorization; no data returned */}}
  useEffect(()=>{
    active.current=true;const c=new AbortController();let alive=true
    api<Cap>(`${base}/capability?${query}`,{signal:c.signal}).then(v=>{if(alive){setCap(v);setTopic(v.topics[0]??null)}}).catch(()=>{if(alive)setError('دریافت قابلیت مجاز ناموفق بود.')})
    return()=>{alive=false;active.current=false;generation.current++;c.abort();current.current?.abort();for(const id of ids.current)void clearRemote(id);ids.current.clear();run.current=null}
  },[query])
  useEffect(()=>{if(preview&&dialog.current&&!dialog.current.open)dialog.current.showModal()},[preview])
  const stop=async()=>{
    generation.current++;current.current?.abort();current.current=null;const ticket=run.current;run.current=null;setBusy(false);setStatus('لغو شد؛ نتیجه دیررس نمایش داده نمی‌شود.')
    if(ticket)try{await api<void>(`${base}/runs/${ticket.runId}/cancel?${query}`,{method:'POST'})}catch{if(active.current)setError('لغو سمت سرور تأیید نشد؛ نمایش محلی متوقف شد.')}
  }
  const clear=async()=>{await stop();const all=[...ids.current];ids.current.clear();setHistory([]);setQuestion('');setPreview(null);setConversation(crypto.randomUUID());setStatus('تاریخچه این نشست پاک شد.');await Promise.all(all.map(clearRemote));input.current?.focus()}
  async function read(ticket:Ticket,after:number,signal:AbortSignal){
    const prefix=`${base}/runs/${ticket.runId}`;const params=`${query}&after=${after}`
    try{const response=await api<Response>(`${prefix}/stream?${params}`,{headers:{Accept:'text/event-stream'},signal});return parseSse(await response.text(),after)}
    catch(e){if(signal.aborted||(e instanceof ApiError&&[401,403,404].includes(e.status)))throw e
      const page=await api<{runId:string;events:unknown}>(`${prefix}/events?${params}`,{signal});if(page.runId!==ticket.runId)throw Error('COPILOT_RUN_MISMATCH');return validateEvents(page.events,after)}
  }
  const submit=async()=>{
    if(busy||current.current||!cap?.enabled||!topic||!question.trim())return
    const request={conversationId:conversation,requestId:crypto.randomUUID(),scope,caseId:caseId??null,topic,question:question.trim()}
    const controller=new AbortController();current.current=controller;const epoch=++generation.current
    let ticket:Ticket|null=null;let cursor=0;let answer:Answer|null=null;let terminal=false
    const alive=()=>active.current&&generation.current===epoch&&!controller.signal.aborted
    const consume=(events:CopilotEvent[])=>{for(const e of events){cursor=e.sequence;if(!alive())return;if(e.text)setStatus(e.text);if(e.answer)answer=e.answer;if(e.type==='done'||e.type==='cancelled')terminal=true}}
    setBusy(true);setError('');setStatus('در حال ثبت درخواست…')
    try{
      if(ids.current.size>=8){const oldest=ids.current.values().next().value;if(oldest){await clearRemote(oldest);ids.current.delete(oldest);setHistory(old=>old.filter(x=>x.id!==oldest))}}
      ticket=await api<Ticket>(`${base}/runs`,{method:'POST',body:JSON.stringify(request),signal:controller.signal})
      if(!validId(ticket.runId)||ticket.conversationId!==request.conversationId||ticket.requestId!==request.requestId||ticket.version!=='1.0')throw Error('COPILOT_TICKET')
      if(!alive()){void clearRemote(ticket.runId);return}run.current=ticket;ids.current.add(ticket.runId)
      consume(await read(ticket,cursor,controller.signal));if(!alive())return
      // POST is idempotent for this exact request. Never automatically repeat execution after a network error.
      let executeError:unknown=null
      const execution=api<void>(`${base}/runs/${ticket.runId}/execute`,{method:'POST',body:JSON.stringify(request),signal:controller.signal}).catch(e=>{executeError=e})
      for(let i=0;i<60&&!terminal&&alive();i++){
        if(executeError instanceof ApiError&&[401,403,404].includes(executeError.status))throw executeError
        try{consume(await read(ticket,cursor,controller.signal))}catch(e){if(controller.signal.aborted||(e instanceof ApiError&&[401,403,404].includes(e.status)))throw e;setStatus('ارتباط قطع شد؛ بازیابی از آخرین رویداد…')}
        if(!terminal&&alive())await new Promise(r=>setTimeout(r,750))
      }
      if(terminal)await execution
      else if(alive()){void api<void>(`${base}/runs/${ticket.runId}/cancel?${query}`,{method:'POST'}).catch(()=>{});controller.abort();setBusy(false);setError('مهلت دریافت نتیجه پایان یافت؛ پردازش مجدد خودکار انجام نشد.')}
      if(!alive())return
      if(!terminal||!answer)throw Error('COPILOT_NO_FINAL_ANSWER')
      setHistory(old=>[...old,{id:ticket!.runId,question:request.question,answer:answer!}].slice(-8));setQuestion('')
    }catch(e){if(alive()){if(e instanceof ApiError&&[401,403,404].includes(e.status)){setHistory([]);setPreview(null)}setError('نتیجه معتبر دریافت نشد؛ درخواست خودکار تکرار نمی‌شود. در صورت نیاز دوباره ارسال کنید.')}}
    finally{if(current.current===controller){current.current=null;run.current=null;if(alive()){setBusy(false);input.current?.focus()}}}
  }
  const download=(a:Answer)=>{const url=URL.createObjectURL(new Blob([reportText(a)],{type:'text/plain;charset=utf-8'}));const element=document.createElement('a');element.href=url;element.download='sakhtyar-copilot-draft.txt';element.click();setTimeout(()=>URL.revokeObjectURL(url),1000)}
  return <section className="sy-copilot" dir="rtl" aria-label="دستیار هوشمند ساخت‌یار">
    <h2>{scope==='CASE'?'دستیار پرونده':scope==='ADMIN'?'دستیار مدیریت':'دستیار عمومی ساخت‌یار'}</h2>
    <p>پاسخ خواندنی و مستند به داده مجاز؛ بدون اجرای مدل یا تغییر خودکار اطلاعات. موضوع را مشخص کنید.</p>
    {!cap&&!error&&<p role="status">در حال دریافت قابلیت…</p>}
    {cap&&!cap.enabled&&<p role="status">دستیار جدید در تنظیمات غیرفعال است. از صفحات موجود سامانه استفاده کنید.</p>}
    {error&&<p role="alert">{error}</p>}
    {cap?.enabled&&<form onSubmit={e=>{e.preventDefault();void submit()}}>
      <label>موضوع<select value={topic??''} onChange={e=>setTopic(e.target.value as Topic)} disabled={busy}>{cap.topics.map(t=><option key={t} value={t}>{labels[t]}</option>)}</select></label>
      <label>پرسش یا توضیح درخواست<textarea ref={input} value={question} onChange={e=>setQuestion(e.target.value)} maxLength={1000} rows={3} disabled={busy} placeholder="مثلاً برای مشارکت در ساخت چه اطلاعاتی لازم است؟" required/></label>
      <small>{question.length} / 1000 · ارسال فایل در این مسیر فعال نیست.</small>
      <div className="sy-copilot-actions"><button type="submit" disabled={busy||!question.trim()||!topic}>بررسی</button><button type="button" disabled={!busy} onClick={()=>void stop()}>لغو</button><button type="button" disabled={busy} onClick={()=>void clear()}>پاک‌کردن گفتگو</button></div>
    </form>}
    <p role="status" aria-live="polite">{status}</p>
    <div aria-label="پاسخ‌های نشست">{history.map(e=><article key={e.id} className="sy-copilot-answer"><p className="sy-copilot-question">{e.question}</p><strong>{statusLabels[e.answer.status]??e.answer.status}</strong><p>{e.answer.text}</p>
      <dl className="sy-copilot-facts">{e.answer.facts.map(f=><div key={f.key}><dt>{f.label}</dt><dd>{f.value} {f.unit}</dd></div>)}</dl>
      {e.answer.evidence.map((v,i)=><details key={i}><summary>شاهد سرویس {i+1}</summary><p>{v.description}</p><p dir="ltr">{v.source} · {v.version} · {v.observedAt} · {v.correlationId}</p></details>)}
      {e.answer.missingFields.length>0&&<><h3>اطلاعات لازم</h3><ul>{e.answer.missingFields.map(f=><li key={f}>{f}</li>)}</ul></>}
      {e.answer.assumptions.map((a,i)=><p key={i}><small>{a}</small></p>)}
      <div className="sy-copilot-actions">{e.answer.links.filter(l=>safeLink(l.path,caseId)).map(l=><Link key={l.path} to={l.path}>{l.label}</Link>)}</div>
      <div className="sy-copilot-actions"><button type="button" onClick={()=>void navigator.clipboard.writeText(reportText(e.answer)).catch(()=>setError('کپی در دسترس نیست.'))}>کپی پاسخ</button><button type="button" onClick={()=>download(e.answer)}>خروجی پیش‌نویس متنی</button>{e.answer.draft&&<button type="button" onClick={ev=>{previewButton.current=ev.currentTarget;setAck(false);setPreview(e.answer)}}>پیش‌نمایش پیشنهاد</button>}</div>
    </article>)}</div>
    {preview&&<dialog ref={dialog} onClose={()=>{setPreview(null);previewButton.current?.focus()}} aria-label="پیش‌نمایش پیشنهاد غیرقابل اجرا"><h3>پیشنهاد بدون تغییر داده</h3><p>{preview.draft?.action}</p><ul>{preview.draft?.fields.map(f=><li key={f}>{f}: ناموجود ← تکمیل دستی توسط کاربر</li>)}</ul><p>هیچ مقدار جدیدی ذخیره یا تأیید اجرایی نمی‌شود.</p><label><input type="checkbox" checked={ack} onChange={e=>setAck(e.target.checked)}/> پیشنهاد را بررسی کردم.</label><div className="sy-copilot-actions"><button type="button" onClick={()=>dialog.current?.close()}>بستن</button><button type="button" disabled={!ack} onClick={()=>{setStatus('بررسی پیشنهاد ثبت محلی شد؛ هیچ تغییری اعمال نشد.');dialog.current?.close()}}>تأیید مشاهده</button></div></dialog>}
  </section>
}
