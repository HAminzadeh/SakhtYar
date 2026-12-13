import { useEffect, useState } from 'react'
import { Alert, Button, Card, Checkbox, Input, Select, Space, Tag } from 'antd'
import { useQueryClient } from '@tanstack/react-query'
import { api } from '../api/client'
import { DraftEvidenceViewer, type ReviewDraft } from '../features/case/DocumentIntelligencePanel'
const ROOT='/api/v1/knowledge/admin/ai-import/public-documents'
type Job={id:string;status:string;sourceSha256:string;bundleSha256?:string;expiresAt:string;importResult?:Record<string,unknown>}
export function PublicDocumentIntelligencePanel(){
  const qc=useQueryClient();const [enabled,setEnabled]=useState(false),[file,setFile]=useState<File|null>(null),[title,setTitle]=useState(''),[reference,setReference]=useState(''),[category,setCategory]=useState('UNCLASSIFIED')
  const [ack,setAck]=useState(false),[stageAck,setStageAck]=useState(false),[job,setJob]=useState<Job|null>(null),[draft,setDraft]=useState<ReviewDraft|null>(null),[busy,setBusy]=useState(false),[error,setError]=useState('')
  useEffect(()=>{const c=new AbortController();void api<{enabled:boolean}>(ROOT+'/capability',{signal:c.signal}).then(v=>setEnabled(v.enabled)).catch(()=>{});return()=>c.abort()},[])
  useEffect(()=>{if(!job||!['QUEUED','RUNNING'].includes(job.status))return;const c=new AbortController();let alive=true;const timer=window.setInterval(()=>{void api<Job>(`${ROOT}/jobs/${job.id}`,{signal:c.signal}).then(v=>{if(alive)setJob(v)}).catch(()=>{if(alive)setError('دریافت وضعیت کار ناموفق بود.')})},2000);return()=>{alive=false;c.abort();window.clearInterval(timer)}},[job?.id,job?.status])
  async function submit(){if(!file)return;setBusy(true);setError('');setDraft(null);setStageAck(false);try{const fd=new FormData();fd.append('file',file);fd.append('title',title);fd.append('reference',reference);fd.append('category',category);fd.append('publicAttested',String(ack));setJob(await api<Job>(ROOT+'/jobs',{method:'POST',body:fd}));setFile(null)}catch{setError('پردازش سند عمومی پذیرفته نشد. فرمت، مجوز، سیاست محلی و اطلاعات منبع را بررسی کنید.')}finally{setBusy(false)}}
  async function preview(){if(!job)return;setBusy(true);try{const r=await api<{job:Job;draft:ReviewDraft}>(`${ROOT}/jobs/${job.id}/preview`);setJob(r.job);setDraft(r.draft)}catch{setError('پیش‌نمایش در دسترس نیست یا زمان اعتبار پایان یافته است.')}finally{setBusy(false)}}
  async function stage(){if(!job||!stageAck||!job.bundleSha256)return;setBusy(true);try{setJob(await api<Job>(`${ROOT}/jobs/${job.id}/stage`,{method:'POST',body:JSON.stringify({bundleSha256:job.bundleSha256,publicAttested:stageAck})}));setDraft(null);setStageAck(false);void qc.invalidateQueries({queryKey:['ai-import-batches']});void qc.invalidateQueries({queryKey:['knowledge-workspace']})}catch{setError('ورود به صف بازبینی ناموفق بود. پیش از تلاش مجدد صف موجود را بررسی کنید.')}finally{setBusy(false)}}
  async function cancel(){if(!job)return;setBusy(true);try{setJob(await api<Job>(`${ROOT}/jobs/${job.id}/cancel`,{method:'POST'}));setDraft(null)}catch{setError('لغو انجام نشد.')}finally{setBusy(false)}}
  if(!enabled)return null
  return <Card title="پردازش محلی سند عمومی و ورود به صف بازبینی" dir="rtl"><Alert type="warning" showIcon message="فقط PDF متنی عمومیِ غیرمحرمانه؛ مدارک پرونده و اطلاعات شخصی ممنوع است. هیچ قانون یا محتوایی خودکار منتشر نمی‌شود."/>
    {error&&<Alert type="error" message={error}/>}
    <Space direction="vertical" style={{width:'100%',marginTop:12}}><label>فایل PDF <input type="file" accept="application/pdf,.pdf" onChange={e=>setFile(e.target.files?.[0]??null)}/></label>
    <Input aria-label="عنوان سند" placeholder="عنوان واقعی سند" value={title} maxLength={700} onChange={e=>setTitle(e.target.value)}/><Input aria-label="مرجع عمومی" placeholder="مرجع عمومی قابل بررسی" value={reference} maxLength={1800} onChange={e=>setReference(e.target.value)}/>
    <Select aria-label="نوع منبع" value={category} onChange={setCategory} options={[['UNCLASSIFIED','نامشخص'],['LAW','قانون'],['EDUCATION','آموزشی'],['TECHNICAL','فنی'],['REFERENCE','مرجع'],['OTHER','سایر']].map(([value,label])=>({value,label}))}/>
    <Checkbox checked={ack} onChange={e=>setAck(e.target.checked)}>عمومی بودن، نبود اطلاعات شخصی و مجاز بودن استفاده از سند را بررسی کرده‌ام.</Checkbox>
    <Button type="primary" loading={busy} disabled={!file||file.size>25*1024*1024||!title.trim()||!reference.trim()||!ack||!!job&&['QUEUED','RUNNING','READY','STAGING'].includes(job.status)} onClick={()=>void submit()}>آماده‌سازی پیش‌نمایش</Button></Space>
    {job&&<Space wrap style={{marginTop:12}}><Tag>{job.status}</Tag><small>مهلت: {new Date(job.expiresAt).toLocaleString('fa-IR')}</small>{job.status==='READY'&&<Button onClick={()=>void preview()} disabled={busy}>مشاهده پیش‌نویس</Button>}{['QUEUED','RUNNING','READY'].includes(job.status)&&<Button danger disabled={busy} onClick={()=>void cancel()}>لغو</Button>}</Space>}
    {draft&&job?.status==='READY'&&<><DraftEvidenceViewer draft={draft}/><Checkbox checked={stageAck} onChange={e=>setStageAck(e.target.checked)}>پیش‌نمایش و عمومی بودن سند را دوباره کنترل کردم؛ فقط ورود به صف بازبینی را تأیید می‌کنم.</Checkbox><Button type="primary" loading={busy} disabled={!stageAck} onClick={()=>void stage()}>ورود به صف موجود دانش</Button></>}
    {job?.status==='STAGED'&&<Alert type="success" message="بسته به صف موجود بازبینی منتقل شد؛ انتشار انجام نشده است." description={JSON.stringify(job.importResult)}/>}
  </Card>
}
