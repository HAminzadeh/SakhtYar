import { Alert, Button, Card, Descriptions, Input, InputNumber, Select, Space, Table, Tag, Typography } from 'antd'
import { useQuery } from '@tanstack/react-query'
import { useEffect, useRef, useState } from 'react'
import { api } from '../../api/client'

type FinancialSource = { id: string; scenarioId: string; currencyCode: string }
type Metric = 'PROFIT' | 'COST' | 'ROI' | 'MARGIN'
type Capability = { version: string; enabled: boolean; legalCoverageCertified: boolean; modelInvoked: boolean; writeEnabled: boolean }
type MetricValue = { metric: Metric; valueText: string | null; unit: string }
type Evidence = { financialAnalysisId: string; feasibilityId: string; scenarioId: string; costSnapshotId: string; urbanEvaluationId: string; financialAt: string; feasibilityAt: string; financeVersion: string; feasibilityVersion: string }
type ResultRow = { option: { evidence: Evidence; legalEvidence: { currentRuleIds: string[]; conflictCount: number; checkedAt: string | null; coverageCertified: boolean } }; state: string; constraints: { constraint: string; result: string; code: string }[]; risks: { type: string; severity: string; likelihood: string; code: string; mitigation: string }[]; metrics: MetricValue[]; contributions: { metric: Metric; normalized: number; weighted: number }[]; score: number | null; rank: number | null }
type Report = { snapshot: { version: string; ruleVersion: string; caseId: string; asOf: string }; snapshotSha256: string; correlationId: string; options: ResultRow[]; weightSensitivity: { changedMetric: Metric; change: string; topIds: string[] }[]; recommendation: string; topIds: string[]; assumptions: { code: string; detail: string }[]; confidence: string; humanReviewRequired: boolean; modelInvoked: boolean; writeEnabled: boolean }
const metrics: Metric[] = ['PROFIT','COST','ROI','MARGIN']
const labels: Record<Metric,string> = { PROFIT:'سود پیش‌بینی‌شده',COST:'هزینه کل',ROI:'بازده سرمایه (ROI)',MARGIN:'حاشیه سود' }
const stateLabel: Record<string,string> = { ELIGIBLE_FOR_COMPARISON:'واجد شرایط مقایسه',BLOCKED:'دارای قید نقض‌شده',INSUFFICIENT_DATA:'اطلاعات یا شواهد ناکافی' }
const initialWeights: Record<Metric,number> = { PROFIT:0,COST:0,ROI:0,MARGIN:0 }
const decimal = /^(?:0|[1-9][0-9]{0,29})(?:\.[0-9]{1,6})?$/

/** No client-side financial arithmetic, storage, final selection, or automatic request. */
export function DecisionComparisonPanel({caseId,financialAnalyses}:{caseId:string;financialAnalyses:FinancialSource[]}) {
  const path = `/api/v1/agents/decisions/cases/${encodeURIComponent(caseId)}`
  const capability = useQuery({queryKey:['ai13-capability',caseId],queryFn:({signal})=>api<Capability>(`${path}/capability`,{signal}),retry:false,staleTime:0,gcTime:0})
  const [ids,setIds]=useState<string[]>([])
  const [budget,setBudget]=useState('')
  const [weights,setWeights]=useState(initialWeights)
  const [report,setReport]=useState<Report|null>(null)
  const [busy,setBusy]=useState(false)
  const [error,setError]=useState(false)
  const active=useRef<AbortController|null>(null)
  const clear=()=>{active.current?.abort();active.current=null;setReport(null);setBusy(false);setError(false)}
  useEffect(()=>()=>{active.current?.abort();active.current=null},[caseId])
  const selected=ids.map(id=>financialAnalyses.find(f=>f.id===id))
  const currency=selected[0]?.currencyCode
  const total=metrics.reduce((sum,m)=>sum+weights[m],0)
  const ready=ids.length>=2&&ids.length<=12&&Boolean(currency)&&selected.every(f=>f?.currencyCode===currency)&&decimal.test(budget)&&total===100
  const execute=async()=>{
    if(!ready||!currency||!capability.data?.enabled)return
    clear();const controller=new AbortController();active.current=controller;setBusy(true)
    // Serialize the decimal budget as a checked JSON number token; do not round through JavaScript Number.
    const criteria=metrics.filter(m=>weights[m]>0).map(metric=>({metric,weight:weights[metric]}))
    const body=`{"version":"1.0","financialAnalysisIds":${JSON.stringify(ids)},"currency":${JSON.stringify(currency)},"maxProjectCost":${budget},"criteria":${JSON.stringify(criteria)}}`
    try{
      const value=await api<Report>(`${path}/compare`,{method:'POST',body,signal:controller.signal})
      if(active.current!==controller||controller.signal.aborted)return
      if(value.snapshot.caseId!==caseId||value.snapshot.version!=='1.0'||!value.humanReviewRequired||value.writeEnabled||value.modelInvoked)throw new Error('Invalid decision report')
      setReport(value)
    }catch{if(active.current===controller&&!controller.signal.aborted)setError(true)}finally{if(active.current===controller){active.current=null;setBusy(false)}}
  }
  if(capability.isError||!capability.data?.enabled)return null
  return <Card title="تصمیم‌یار مشارکت — مقایسه خواندنی" dir="rtl">
    <Space direction="vertical" size="middle" style={{width:'100%'}}>
      <Alert type="warning" showIcon message="خروجی صرفاً برای بررسی انسانی است" description="پوشش کامل حقوقی و مجوز ساخت هنوز تأیید نشده است. گزینه‌های ناقص یا نامعتبر رتبه نمی‌گیرند؛ هیچ انتخاب، ثبت یا ارسال رسمی انجام نمی‌شود."/>
      <label htmlFor="ai13-options">۲ تا ۱۲ تحلیل مالی ذخیره‌شده با ارز یکسان</label>
      <Select id="ai13-options" mode="multiple" maxCount={12} value={ids} onChange={v=>{clear();setIds(v)}} style={{width:'100%'}} options={financialAnalyses.map(f=>({value:f.id,label:`${f.currencyCode} | ${f.id}`}))}/>
      <label htmlFor="ai13-budget">حداکثر هزینه پروژه ({currency??'ارز گزینه‌ها'})</label>
      <Input id="ai13-budget" value={budget} maxLength={37} onChange={e=>{clear();setBudget(e.target.value)}} placeholder="عدد دقیق بدون جداکننده، با ارقام لاتین" inputMode="decimal"/>
      <Space wrap>{metrics.map(m=><div key={m}><label htmlFor={`ai13-weight-${m}`}>{labels[m]} (%)</label><br/><InputNumber id={`ai13-weight-${m}`} min={0} max={100} precision={0} value={weights[m]} onChange={n=>{clear();setWeights(old=>({...old,[m]:n??0}))}}/></div>)}</Space>
      <Typography.Text>مجموع وزن‌ها: {total} از ۱۰۰</Typography.Text>
      <Space><Button type="primary" disabled={!ready||busy} loading={busy} onClick={()=>void execute()}>مقایسه گزینه‌ها</Button><Button disabled={!busy&&!report} onClick={clear}>لغو / پاک‌کردن گزارش</Button></Space>
      {error&&<Alert showIcon type="error" message="گزارش در دسترس نیست یا داده‌ها قابل اعتبارسنجی نیستند. هیچ نتیجه‌ای ثبت نشده است."/>}
      {report&&<>
        <Alert type={report.topIds.length?'info':'warning'} showIcon message={report.topIds.length?'نتیجه رتبه‌بندی برای بازبینی انسانی':'هیچ گزینه‌ای برای رتبه‌بندی معتبر نیست'} description="احتمال و اطمینان آماری نامشخص است؛ قیمت، مجوز و زمان اجرای روز باید جداگانه بررسی شوند."/>
        <Descriptions bordered size="small" column={1}><Descriptions.Item label="نسخه قواعد">{report.snapshot.ruleVersion}</Descriptions.Item><Descriptions.Item label="زمان ارزیابی">{report.snapshot.asOf}</Descriptions.Item><Descriptions.Item label="هش Snapshot"><Typography.Text copyable>{report.snapshotSha256}</Typography.Text></Descriptions.Item><Descriptions.Item label="شناسه پیگیری">{report.correlationId}</Descriptions.Item></Descriptions>
        <Table<ResultRow> rowKey={r=>r.option.evidence.financialAnalysisId} dataSource={report.options} pagination={false} scroll={{x:900}} columns={[
          {title:'تحلیل مالی',render:(_,r)=><Typography.Text copyable>{r.option.evidence.financialAnalysisId}</Typography.Text>},
          {title:'وضعیت',render:(_,r)=><Tag>{stateLabel[r.state]??r.state}</Tag>},
          ...metrics.map(m=>({title:labels[m],render:(_:unknown,r:ResultRow)=>{const v=r.metrics.find(x=>x.metric===m);return v?.valueText!=null?`${v.valueText} ${v.unit}`:'نامشخص'}})),
          {title:'رتبه',render:(_,r)=>r.rank??'—'},{title:'امتیاز',render:(_,r)=>r.score??'—'}
        ]} expandable={{expandedRowRender:r=><Space direction="vertical" style={{width:'100%'}}><Descriptions size="small" column={1} bordered><Descriptions.Item label="امکان‌سنجی">{r.option.evidence.feasibilityId}</Descriptions.Item><Descriptions.Item label="ارزیابی مقررات">{r.option.evidence.urbanEvaluationId}</Descriptions.Item><Descriptions.Item label="Snapshot هزینه">{r.option.evidence.costSnapshotId}</Descriptions.Item><Descriptions.Item label="زمان محاسبه مالی">{r.option.evidence.financialAt}</Descriptions.Item><Descriptions.Item label="زمان امکان‌سنجی">{r.option.evidence.feasibilityAt}</Descriptions.Item><Descriptions.Item label="شواهد جاری">{r.option.legalEvidence.currentRuleIds.join('، ')||'نامشخص'}</Descriptions.Item></Descriptions>{r.constraints.map(c=><Typography.Text key={c.constraint}>{c.constraint}: {c.result} ({c.code})</Typography.Text>)}{r.risks.map((v,i)=><Typography.Text key={`${v.code}-${i}`}>{v.type} — {v.code} — {v.severity} — احتمال نامشخص</Typography.Text>)}{r.contributions.map(v=><Typography.Text key={v.metric}>{labels[v.metric]}: {v.normalized} × وزن نرمال‌شده = {v.weighted}</Typography.Text>)}</Space>}}/>
        {report.weightSensitivity.length>0&&<Card size="small" title="حساسیت رتبه نسبت به وزن معیارها">{report.weightSensitivity.map(s=><div key={`${s.changedMetric}-${s.change}`}>{labels[s.changedMetric]} × {s.change}: {s.topIds.join('، ')}</div>)}</Card>}
        <Card size="small" title="فرضیات و محدودیت‌ها">{report.assumptions.map(a=><div key={a.code}>{a.code}: {a.detail}</div>)}</Card>
      </>}
    </Space>
  </Card>
}
