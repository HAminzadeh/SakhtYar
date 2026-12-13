import { useEffect, useState } from 'react'
import { Alert, Button, Checkbox, Input, Modal, Select, Space, Tag } from 'antd'
import { api } from '../../api/client'

type Job = {id:string;status:string;revision:number;attempts:number;failureCode?:string;draftSha256?:string;retryable:boolean}
type Status = {enabled:boolean;supported:boolean;job:Job|null}
type Page = {page:number|null;method:string;raw:string;normalized:string;confidence:number|null;flags:string[]}
type Evidence = {page:number|null;start:number;end:number;quote:string;kind?:string;value?:string;unit?:string;method:string;status:string}
type Raster = {page:number;media_type:string;base64:string}
export type ReviewDraft = {source_sha256:string;category_suggestions:string[];pages:Page[];measurements:Evidence[];references:Evidence[];typed_fields:Evidence[];contract_candidates:Evidence[];contract_topics_not_detected:string[];tables:{page:number|null;rows:string[][]}[];page_previews:Raster[];layout_status:string}
type DraftResponse = {draft:ReviewDraft;review?:{decision:string;category:string;corrections:Record<string,string>}}
const categories=['UNCLASSIFIED','OWNERSHIP','CONTRACT','EDUCATION','LAW','PROPERTY','ENGINEERING','FINANCE']
const labels:Record<string,string>={UNCLASSIFIED:'نامشخص',OWNERSHIP:'مالکیت',CONTRACT:'قرارداد',EDUCATION:'آموزشی',LAW:'قانون',PROPERTY:'ملکی',ENGINEERING:'مهندسی',FINANCE:'مالی',QUEUED:'در صف',RUNNING:'در حال پردازش',FAILED:'ناموفق / نیازمند بررسی',CANCELLED:'لغو شده',REVIEW_REQUIRED:'آماده بازبینی',ACCEPTED:'پذیرفته برای بررسی بعدی',REJECTED:'رد شده'}
const correctionKeys=[['owner','مالک پیشنهادی'],['date','تاریخ پیشنهادی'],['registration','پلاک ثبتی پیشنهادی'],['area','مساحت و واحد'],['amount','مبلغ و واحد'],['note','شرح کنترل منبع (حداقل ۱۲ نویسه)']] as const

export function DraftEvidenceViewer({draft}:{draft:ReviewDraft}){
  const [index,setIndex]=useState(0)
  const page=draft.pages[Math.min(index,Math.max(0,draft.pages.length-1))]
  if(!page)return null
  const preview=draft.page_previews?.find(p=>p.page===page.page&&p.media_type==='image/jpeg'&&p.base64.length<=140000&&/^[A-Za-z0-9+/=]+$/.test(p.base64))
  const evidence=[...draft.measurements,...draft.references,...draft.typed_fields,...draft.contract_candidates].filter(e=>e.page===page.page)
  return <section dir="rtl" aria-label="بازبینی شواهد استخراج‌شده">
    <Alert type="warning" showIcon message="همه موارد پیشنهادی و نیازمند بررسی اصل سند هستند. شواهد OCR ممکن است اشتباه باشند."/>
    <Space wrap style={{margin:'12px 0'}}><Select aria-label="صفحه سند" value={Math.min(index,draft.pages.length-1)} onChange={setIndex} options={draft.pages.map((p,i)=>({value:i,label:p.page===null?'صفحه نامعلوم (Word)':`صفحه ${p.page}`}))}/><Tag>{page.method}</Tag>{page.confidence!==null&&<Tag>اطمینان OCR: {Math.round(page.confidence*100)}٪ (تضمین صحت نیست)</Tag>}{page.flags.map(flag=><Tag key={flag}>{flag}</Tag>)}</Space>
    <div style={{display:'flex',flexWrap:'wrap',gap:12}}>
      <div style={{flex:'1 1 300px',minWidth:0}}><strong>نمای اصل صفحه (رستر محلی)</strong>{preview?<img alt={`صفحه ${page.page} سند`} src={`data:image/jpeg;base64,${preview.base64}`} style={{display:'block',maxWidth:'100%',maxHeight:480,objectFit:'contain'}}/>:<p>پیش‌نمایش رستر برای این صفحه موجود نیست؛ فایل اصلی را جداگانه بررسی کنید.</p>}
        <strong>متن استخراج‌شده بدون اصلاح</strong><pre dir="auto" style={{whiteSpace:'pre-wrap',overflowWrap:'anywhere',maxHeight:320,overflow:'auto'}}>{page.raw||'متن قابل استخراج نیست'}</pre>
        <details><summary>متن نرمال‌شده (فقط برای جست‌وجو)</summary><pre style={{whiteSpace:'pre-wrap',overflowWrap:'anywhere'}}>{page.normalized}</pre></details>
      </div>
      <div style={{flex:'1 1 300px',minWidth:0}}><strong>شواهد و فیلدهای پیشنهادی</strong><div style={{maxHeight:600,overflow:'auto'}}>{evidence.length===0?<p>شاهد ساختاریافته‌ای پیدا نشد.</p>:evidence.map((e,i)=><div key={`${e.start}-${e.end}-${i}`} style={{borderBottom:'1px solid #aaa',padding:'8px 0'}}><Tag>{e.kind??(e.unit?'اندازه / مبلغ':'ارجاع')}</Tag><span>{e.value??''} {e.unit??''}</span><blockquote style={{whiteSpace:'pre-wrap',overflowWrap:'anywhere'}}>{e.quote}</blockquote><small>بازه نویسه {e.start}–{e.end} • {e.method}</small></div>)}</div>
        {draft.contract_topics_not_detected?.length>0&&<Alert type="info" message="موضوعات شناسایی‌نشده (به معنای نبود بند نیست)" description={draft.contract_topics_not_detected.join('، ')}/>}
      </div>
    </div>
    {draft.tables?.filter(t=>t.page===page.page).map((table,i)=><details key={i}><summary>جدول پیشنهادی {i+1} (ساختار تأیید نشده)</summary><div style={{overflow:'auto'}}><table style={{borderCollapse:'collapse'}}><tbody>{table.rows.map((row,j)=><tr key={j}>{row.map((cell,k)=><td key={k} style={{border:'1px solid #aaa',padding:6,whiteSpace:'pre-wrap'}}>{cell}</td>)}</tr>)}</tbody></table></div></details>)}
  </section>
}

export function DocumentIntelligencePanel({documentId}:{documentId:string}){
  const root=`/api/v1/documents/${documentId}/intelligence`
  const [open,setOpen]=useState(false),[status,setStatus]=useState<Status|null>(null),[draft,setDraft]=useState<DraftResponse|null>(null)
  const [error,setError]=useState(''),[busy,setBusy]=useState(false),[category,setCategory]=useState('UNCLASSIFIED'),[corrections,setCorrections]=useState<Record<string,string>>({}),[ack,setAck]=useState(false)
  const job=status?.job
  useEffect(()=>{
    if(!open)return
    const controller=new AbortController();let alive=true
    const refresh=async()=>{try{const next=await api<Status>(root,{signal:controller.signal});if(alive){setStatus(old=>old?.job&&next.job&&old.job.id===next.job.id&&old.job.revision>next.job.revision?old:next);setError('')}}catch{if(alive){setStatus(null);setDraft(null);setError('دریافت وضعیت یا مجوز پردازش ناموفق بود.')}}}
    void refresh();const timer=window.setInterval(()=>void refresh(),2500)
    return()=>{alive=false;controller.abort();window.clearInterval(timer)}
  },[open,root])
  useEffect(()=>{setDraft(null);setAck(false);setCategory('UNCLASSIFIED');setCorrections({})},[job?.id,job?.revision,open])
  async function action(path:string,body?:object){setBusy(true);setError('');try{const j=await api<Job>(root+path,{method:'POST',...(body?{body:JSON.stringify(body)}:{})});setStatus(old=>old?{...old,job:j}:old)}catch{setError('عملیات انجام نشد؛ وضعیت و مجوز را دوباره بررسی کنید.')}finally{setBusy(false)}}
  async function load(){if(!job)return;setBusy(true);setError('');try{setDraft(await api<DraftResponse>(`${root}/jobs/${job.id}/draft`))}catch{setError('خواندن پیش‌نویس مجاز نیست یا نسخه تغییر کرده است.')}finally{setBusy(false)}}
  function close(){setOpen(false);setStatus(null);setDraft(null);setCorrections({});setAck(false);setError('')}
  return <><Button size="small" onClick={()=>setOpen(true)}>پردازش هوشمند و بازبینی</Button><Modal open={open} title="پردازش محلی سند پرونده" onCancel={close} footer={null} width={1100} destroyOnHidden>
    <div dir="rtl"><Space wrap><Button href={`/api/v1/documents/${documentId}/content`} target="_blank" rel="noopener noreferrer">دریافت فایل اصلی</Button>{job&&<Tag>{labels[job.status]??job.status} • تلاش {job.attempts}/3</Tag>}</Space>
    {error&&<Alert type="error" message={error}/>}{!status&&!error&&<p>در حال بررسی قابلیت و مجوز…</p>}
    {status&&!status.enabled&&<Alert type="info" message="پردازش هوشمند هنوز توسط مدیر سامانه فعال نشده است."/>}
    {status?.enabled&&!status.supported&&<Alert type="warning" message="این فرمت برای پردازش هوشمند فعلی پشتیبانی نمی‌شود."/>}
    {status?.enabled&&status.supported&&<Space wrap style={{margin:'12px 0'}}>
      {!job&&<Button type="primary" loading={busy} onClick={()=>void action('/jobs')}>ایجاد کار پردازش</Button>}
      {job?.retryable&&<Button disabled={busy} onClick={()=>void action(`/jobs/${job.id}/resume`,{revision:job.revision})}>ادامه / تلاش مجدد</Button>}
      {job&&['QUEUED','RUNNING'].includes(job.status)&&<Button danger disabled={busy} onClick={()=>void action(`/jobs/${job.id}/cancel`,{revision:job.revision})}>لغو</Button>}
      {job&&['REVIEW_REQUIRED','ACCEPTED','REJECTED'].includes(job.status)&&<Button type="primary" loading={busy} onClick={()=>void load()}>مشاهده نتیجه</Button>}
    </Space>}
    {job?.failureCode&&<Alert type="warning" message={job.failureCode}/>}
    {draft&&job&&<><DraftEvidenceViewer draft={draft.draft}/>{draft.review&&<Alert type="info" message="تصمیم ثبت‌شده فقط برای پیش‌نویس" description={JSON.stringify(draft.review.corrections)}/>}
      {job.status==='REVIEW_REQUIRED'&&<section style={{marginTop:16}}><h3>ثبت تصمیم روی همین نسخه پیش‌نویس</h3><Select aria-label="دسته‌بندی کارشناسی" value={category} onChange={setCategory} options={categories.map(c=>({value:c,label:labels[c]}))}/><div style={{display:'grid',gap:8,margin:'12px 0'}}>{correctionKeys.map(([key,label])=><label key={key}>{label}<Input value={corrections[key]??''} maxLength={1000} onChange={e=>setCorrections(old=>({...old,[key]:e.target.value}))}/></label>)}</div>
      <Checkbox checked={ack} onChange={e=>setAck(e.target.checked)}>اصل سند و شواهد را بررسی کردم؛ این تصمیم به معنی تأیید قانونی یا انتشار نیست.</Checkbox><Space wrap style={{marginTop:12}}>{[['ACCEPT_DRAFT','پذیرش پیش‌نویس'],['REJECT_DRAFT','رد پیش‌نویس']].map(([decision,label])=><Button key={decision} disabled={busy||!ack||(corrections.note??'').trim().length<12||!job.draftSha256} onClick={()=>void action(`/jobs/${job.id}/review`,{revision:job.revision,draftSha256:job.draftSha256,decision,category,acknowledged:ack,corrections:Object.fromEntries(Object.entries(corrections).filter(([,v])=>v.trim()))})}>{label}</Button>)}</Space></section>}
    </>}
    </div></Modal></>
}
