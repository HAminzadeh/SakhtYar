import {Alert,Button,Card,Input,InputNumber,Select,Space,Tag,Typography} from 'antd'
import {useEffect,useRef,useState} from 'react'
import {api} from '../api/client'

type Definition='DOCUMENT_REVIEW'|'MARKET_FRESHNESS'
type Target={definition:Definition,documentId:string|null,city:string|null,periodDays:number|null}
type Process={id:string,owner:string,trigger:string,permission:string,slaSeconds:number,effect:string,state:string}
type Catalog={enabled:boolean,emergencyStopped:boolean,schedulerEnabled:boolean,externalEffectsEnabled:boolean,processes:Process[]}
type Preview={definitionVersion:string,definition:Definition,componentId:string,effect:string,currentState:string,timeoutSeconds:number}
type Step={stepId:string,componentId:string,status:string,reasonCode:string,startedAt:string,completedAt:string}
type Run={id:string,status:string,startedAt:string,completedAt:string,steps:Step[]}
type Schedule={timezone:string,localTime:string,status:string,instant:string|null}
const base='/api/v1/intelligence/automation'
const uuid=/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i
function newEvent(){
 const bytes=crypto.getRandomValues(new Uint8Array(16));bytes[6]=(bytes[6]&15)|64;bytes[8]=(bytes[8]&63)|128
 const h=Array.from(bytes,v=>v.toString(16).padStart(2,'0')).join('')
 return `${h.slice(0,8)}-${h.slice(8,12)}-${h.slice(12,16)}-${h.slice(16,20)}-${h.slice(20)}`
}
const translations:Record<string,string>={
 DOCUMENT_REVIEW:'کنترل بازبینی مدارک',MARKET_FRESHNESS:'کنترل تازگی بازار',CASE_INTAKE:'ورود پرونده',MISSING_DOCUMENTS:'کنترل مدارک ناقص',KNOWLEDGE_REINDEX:'نمایه‌سازی دانش',REPORT_DRAFT:'پیش‌نویس گزارش',REGULATION_RISK_ALERT:'هشدار مقررات و ریسک',PROJECT_FOLLOWUP:'پیگیری پروژه',
 COMPLETED:'تکمیل بررسی',PARTIAL:'ناقص / نیازمند پیگیری',NEEDS_INPUT:'نیازمند ورودی',APPROVAL_REQUIRED:'نیازمند تأیید انسانی',FAILED:'ناموفق',CANCELLED:'لغو شده',BLOCKED:'مسدود',AVAILABLE_IF_ENABLED:'آماده پس از فعال‌سازی',
 DOCUMENT_DISABLED:'پردازش مدارک غیرفعال',DOCUMENT_UNSUPPORTED:'نوع مدرک پشتیبانی نمی‌شود',NEEDS_DOCUMENT_JOB:'ابتدا درخواست پردازش مدرک ثبت شود',MARKET_READ_ONLY:'پیش‌نمایش ساختاری؛ بدون تحلیل داده',QUEUED:'در صف',RUNNING:'در حال اجرا',REVIEW_REQUIRED:'منتظر بازبینی انسانی',ACCEPTED:'پیش‌نویس بازبینی‌شده',REJECTED:'رد شده',VALID:'زمان معتبر',DST_GAP_SKIPPED:'زمان ناموجود؛ حذف نوبت',DST_OVERLAP_EARLIER:'زمان تکراری؛ انتخاب رخداد زودتر'
}
export default function AutomationProductPanel({fa}:{fa:boolean}){
 const t=(v:string)=>fa?(translations[v]??v):v
 const [catalog,setCatalog]=useState<Catalog|null>(null),[definition,setDefinition]=useState<Definition>('DOCUMENT_REVIEW')
 const [documentId,setDocumentId]=useState(''),[city,setCity]=useState(''),[days,setDays]=useState<number|null>(30)
 const [eventId,setEventId]=useState(''),[preview,setPreview]=useState<Preview|null>(null),[runs,setRuns]=useState<Run[]>([])
 const [busy,setBusy]=useState(false),[error,setError]=useState(false),[unavailable,setUnavailable]=useState(false)
 const [zone,setZone]=useState('Asia/Tehran'),[date,setDate]=useState(''),[time,setTime]=useState('09:00'),[schedule,setSchedule]=useState<Schedule|null>(null)
 const pending=useRef<AbortController|null>(null),active=useRef(false)
 useEffect(()=>{
  const abort=new AbortController();active.current=true
  void api<Catalog>(`${base}/catalog`,{signal:abort.signal}).then(v=>{if(!abort.signal.aborted)setCatalog(v)}).catch(()=>{if(!abort.signal.aborted)setUnavailable(true)})
  return()=>{active.current=false;abort.abort();pending.current?.abort();pending.current=null}
 },[])
 const enabled=Boolean(catalog?.enabled&&!catalog?.emergencyStopped)
 const target:Target=definition==='DOCUMENT_REVIEW'?{definition,documentId:documentId.trim(),city:null,periodDays:null}:{definition,documentId:null,city:city.trim(),periodDays:days}
 const valid=definition==='DOCUMENT_REVIEW'?uuid.test(documentId.trim()):city.trim().length>0&&days!==null&&Number.isInteger(days)&&days>=1&&days<=90
 const invalidate=()=>{setPreview(null);setRuns([]);setError(false);setEventId('')}
 const request=async <T,>(path:string,body:unknown,done:(value:T)=>void)=>{
  if(pending.current)return
  const abort=new AbortController();pending.current=abort;setBusy(true);setError(false)
  try{const value=await api<T>(`${base}/${path}`,{method:'POST',body:JSON.stringify(body),signal:abort.signal});if(active.current&&!abort.signal.aborted)done(value)}
  catch{if(active.current&&!abort.signal.aborted)setError(true)}
  finally{if(pending.current===abort){pending.current=null;if(active.current)setBusy(false)}}
 }
 const run=()=>{
  if(!preview||!uuid.test(eventId))return
  void request<Run>('run',{target,eventId},value=>setRuns(previous=>[value,...previous.filter(r=>r.id!==value.id)].slice(0,20)))
 }
 return <Card title={fa?'اتوماسیون هوشمند فرایندهای محصول':'Governed product automation'}>
  <div dir={fa?'rtl':'ltr'}>
   <Space direction="vertical" size="middle" style={{width:'100%'}}>
    <Alert showIcon type="info" message={fa?'فقط بررسی خواندنی و اجرای دستی؛ بدون ثبت نتیجه دامنه یا ارسال پیام.':'Manual read-only checks only; no domain publication or message delivery.'}/>
    {unavailable&&<Alert showIcon type="warning" message={fa?'دسترسی یا سرویس اتوماسیون در دسترس نیست.':'Automation access or service unavailable.'}/>}
    {catalog&&<>
     <Space wrap><Tag color={enabled?'green':'default'}>{enabled?(fa?'فعال':'Enabled'):(fa?'غیرفعال':'Disabled')}</Tag><Tag>{fa?'زمان‌بندی اجرایی: خاموش':'Scheduler: off'}</Tag><Tag>{fa?'ارسال خارجی: خاموش':'External delivery: off'}</Tag></Space>
     <details><summary>{fa?'کاتالوگ فرایندها و مجوزها':'Process catalog and permissions'}</summary>
      {catalog.processes.map(p=><div key={p.id} style={{padding:'6px 0'}}><Typography.Text strong>{t(p.id)}</Typography.Text> <Tag>{t(p.state)}</Tag><Typography.Text type="secondary">{p.owner} · {p.trigger} · {p.permission} · {p.slaSeconds>0?`${p.slaSeconds}s`:'—'} · {p.effect}</Typography.Text></div>)}
     </details>
     {!enabled&&<Alert showIcon type="warning" message={fa?'فعال‌سازی فقط با تنظیمات سرور و پس از پذیرش امنیتی انجام می‌شود.':'Activation requires server configuration and security acceptance.'}/>}
     <label>{fa?'فرایند':'Process'}<Select<Definition> aria-label={fa?'فرایند':'Process'} style={{width:'100%'}} disabled={busy||!enabled} value={definition} onChange={v=>{setDefinition(v);invalidate()}} options={[{value:'DOCUMENT_REVIEW',label:t('DOCUMENT_REVIEW')},{value:'MARKET_FRESHNESS',label:t('MARKET_FRESHNESS')}]}/></label>
     {definition==='DOCUMENT_REVIEW'?<><label>{fa?'شناسه مدرک':'Document UUID'}<Input dir="ltr" value={documentId} disabled={busy||!enabled} maxLength={36} onChange={e=>{setDocumentId(e.target.value);invalidate()}}/></label><Typography.Text type="secondary">{fa?'برای استخراج، لغو، بازیابی و تأیید پیش‌نویس، از رابط موجود بررسی هوشمند مدارک استفاده کنید. این فرایند فقط وضعیت همان کار را کنترل می‌کند.':'Use the existing document intelligence panel to extract, cancel, resume and review drafts. This flow only checks that job.'}</Typography.Text></>:<><label>{fa?'شهر':'City'}<Input value={city} disabled={busy||!enabled} maxLength={120} onChange={e=>{setCity(e.target.value);invalidate()}}/></label><label>{fa?'دوره داده (روز)':'Data window (days)'}<InputNumber<number> min={1} max={90} precision={0} value={days} disabled={busy||!enabled} onChange={v=>{setDays(v);invalidate()}}/></label></>}
     <Space wrap><Button disabled={!enabled||!valid||busy} onClick={()=>void request<Preview>('preview',target,v=>{setPreview(v);if(!eventId)setEventId(newEvent())})}>{fa?'پیش‌نمایش بدون اجرا':'Dry-run preview'}</Button><Button disabled={!enabled||!valid||busy} onClick={()=>void request<Run[]>('history',target,setRuns)}>{fa?'تاریخچه این ورودی':'Target history'}</Button></Space>
     {preview&&<><Alert type="info" showIcon message={`${t(preview.currentState)} · v${preview.definitionVersion} · ${preview.timeoutSeconds}s`} description={preview.componentId}/><label>{fa?'شناسه رویداد (برای تکرار امن همان شناسه را نگه دارید)':'Event UUID (reuse for safe replay)'}<Input dir="ltr" value={eventId} maxLength={36} disabled={busy} onChange={e=>setEventId(e.target.value)}/></label><Space wrap><Button type="primary" disabled={!enabled||busy||!uuid.test(eventId)} onClick={run}>{fa?'اجرای بررسی خواندنی':'Run read-only check'}</Button><Button disabled={busy} onClick={()=>setEventId(newEvent())}>{fa?'رویداد جدید':'New event'}</Button></Space></>}
     {runs.map(r=><Card size="small" key={r.id} title={<Space wrap><Tag>{t(r.status)}</Tag><Typography.Text code>{r.id}</Typography.Text></Space>}>
      <Typography.Text type="secondary">{r.startedAt} — {r.completedAt}</Typography.Text>
      {r.steps.map(s=><div key={s.stepId}><Tag>{t(s.status)}</Tag> {s.componentId} · {s.reasonCode}</div>)}
      {definition==='MARKET_FRESHNESS'&&r.status!=='COMPLETED'&&<Alert type="warning" message={fa?'هشدار داخل پنل: تازگی داده تأیید نشد. هیچ اعلان بیرونی ارسال نشده است.':'Panel alert: market freshness not confirmed. No external notification sent.'}/>}
     </Card>)}
     <details><summary>{fa?'پیش‌نمایش زمان محلی (بدون ایجاد زمان‌بندی)':'Local schedule preview (no scheduling)'}</summary><Space direction="vertical" style={{width:'100%',marginTop:8}}>
      <label>{fa?'منطقه زمانی IANA':'IANA timezone'}<Input value={zone} maxLength={80} disabled={busy} onChange={e=>{setZone(e.target.value);setSchedule(null)}}/></label>
      <label>{fa?'تاریخ میلادی (YYYY-MM-DD)':'Date (YYYY-MM-DD)'}<Input dir="ltr" value={date} placeholder="2027-01-15" maxLength={10} disabled={busy} onChange={e=>{setDate(e.target.value);setSchedule(null)}}/></label>
      <label>{fa?'ساعت (HH:MM)':'Time (HH:MM)'}<Input dir="ltr" value={time} maxLength={5} disabled={busy} onChange={e=>{setTime(e.target.value);setSchedule(null)}}/></label>
      <Button disabled={busy||!zone.trim()||!/^\d{4}-\d{2}-\d{2}$/.test(date)||!/^\d{2}:\d{2}$/.test(time)} onClick={()=>void request<Schedule>('schedule-preview',{timezone:zone,date,time},setSchedule)}>{fa?'محاسبه زمان':'Preview time'}</Button>
      {schedule&&<Alert type="info" message={`${t(schedule.status)} · ${schedule.instant??'—'}`}/>}
     </Space></details>
    </>}
    {error&&<Alert showIcon type="error" message={fa?'درخواست کامل نشد. مجوز و ورودی را بررسی کنید؛ برای تکرار همان رویداد، شناسه را تغییر ندهید.':'Request did not complete. Check access and input; keep the event UUID unchanged for replay.'}/>}
   </Space>
  </div>
 </Card>
}
