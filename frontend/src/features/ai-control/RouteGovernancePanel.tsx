import {useState} from 'react'
import {Alert,Button,Card,Checkbox,Input,InputNumber,Modal,Select,Space,Table,Typography} from 'antd'
import {api} from '../../api/client'
import {useAuth} from '../../auth/AuthProvider'
import {applyBody,canApply,changedFields,emptyConfig,routeConfig,routeStamp,type Config,type Preview,type Snapshot,type Stamp} from './routeProtocol'

type Row=Record<string,unknown>
type Props={routes:Row[];providers:Row[];models:Row[];agents:Row[];onChanged:()=>void}
const routeBase='/api/v1/admin/ai/routes'
export function RouteGovernancePanel(props:Props){
 const {user,hasPermission}=useAuth();if(user?.role!=='ADMIN'||!hasPermission('AI_MANAGE'))return null;
 return <RouteEditor key={`${user.id}:${user.role}:${user.permissions.slice().sort().join(',')}`} {...props}/>;
}
function RouteEditor({routes,providers,models,agents,onChanged}:Props){
 const [config,setConfig]=useState<Config|null>(null),[stamp,setStamp]=useState<Stamp|null>(null),[preview,setPreview]=useState<Preview|null>(null),[undo,setUndo]=useState<Preview|null>(null),[confirmed,setConfirmed]=useState(false),[busy,setBusy]=useState(false),[error,setError]=useState(''),[notice,setNotice]=useState('');
 const update=<K extends keyof Config,>(key:K,value:Config[K])=>{setConfig(old=>old?{...old,[key]:value}:null);setPreview(null);setConfirmed(false)};
 const choose=(agent:string)=>{try{const rows=routes.filter(r=>String(r.agent_code).toUpperCase()===agent);if(rows.length>1)throw Error();setStamp(routeStamp(rows[0]));setConfig(rows[0]?routeConfig(rows[0]):emptyConfig(agent));setPreview(null);setConfirmed(false);setError('');setUndo(null);setNotice('')}catch{setError('نسخه مسیر نامعتبر یا چندگانه است.')}};
 const prepare=async()=>{if(!config||!stamp||busy)return;setBusy(true);setError('');setPreview(null);setConfirmed(false);try{const p=await api<Preview>(`${routeBase}/preview`,{method:'POST',body:JSON.stringify({expected:stamp,config,confirmed:false,action:'CHANGE'})});setPreview(p)}catch{setError('اعتبارسنجی ناموفق است؛ مسیر محلی، نسخه، مدل و مجوزها را بررسی کنید.')}finally{setBusy(false)}};
 const apply=async()=>{if(!canApply(preview,confirmed,Date.now())||!preview||busy)return;setBusy(true);setError('');try{const r=await api<{current:Snapshot;undo:Preview|null}>(routeBase,{method:'POST',body:JSON.stringify(applyBody(preview))});setConfig(r.current.config);setStamp(r.current.stamp);setUndo(r.undo);setPreview(null);setConfirmed(false);setNotice('نسخه جدید ثبت شد. سلامت اجرایی مسیر جداگانه بررسی می‌شود.');onChanged()}catch{setError('ذخیره انجام نشد؛ ممکن است پیش‌نمایش منقضی یا مسیر هم‌زمان تغییر کرده باشد.');setPreview(null);setConfirmed(false);onChanged()}finally{setBusy(false)}};
 const ids=['primary','fallback','canary'] as const;
 return <Card title="ویرایش نسخه‌دار مسیر" dir="rtl"><Space direction="vertical" style={{width:'100%'}}>
 <Alert type="info" message="تغییر نیازمند پیش‌نمایش و تأیید است؛ Canary همچنان مجوز اجرایی ندارد. رسید بازگشت فقط تا دو دقیقه و در همین Instance معتبر است."/>
 <Select aria-label="عامل" placeholder="عامل را انتخاب کنید" value={config?.agentCode} disabled={busy} options={agents.map(r=>({value:String(r.type),label:String(r.name??r.type)}))} onChange={choose} style={{width:'100%'}}/>
 {config&&stamp&&<><Typography.Text>Revision: {stamp.revision}</Typography.Text>
 {ids.map(k=>{const pk=`${k}ProviderId` as const,mk=`${k}ModelId` as const;return <Space wrap key={k}><Typography.Text>{k}</Typography.Text><Select aria-label={`${k} provider`} allowClear disabled={busy} value={config[pk]??undefined} placeholder="ارائه‌دهنده" style={{minWidth:180}} options={providers.map(p=>({value:String(p.id),label:String(p.display_name??p.code)}))} onChange={v=>{setConfig(old=>old?{...old,[pk]:v??null,[mk]:null}:null);setPreview(null);setConfirmed(false)}}/><Select aria-label={`${k} model`} allowClear disabled={busy} value={config[mk]??undefined} placeholder="مدل" style={{minWidth:180}} options={models.filter(m=>String(m.provider_id)===config[pk]).map(m=>({value:String(m.id),label:String(m.display_name??m.code)}))} onChange={v=>update(mk,v??null)}/></Space>})}
 <Space wrap><label>استراتژی <Select aria-label="استراتژی" value={config.routingStrategy} disabled={busy} options={['PRIMARY_FALLBACK','CANARY'].map(value=>({value,label:value}))} onChange={v=>update('routingStrategy',v)}/></label><label>Canary % <InputNumber aria-label="درصد Canary" min={0} max={100} precision={0} value={config.canaryWeightPercent} disabled={busy} onChange={v=>update('canaryWeightPercent',v??0)}/></label><label>Timeout (s) <InputNumber min={1} max={300} precision={0} value={config.timeoutSeconds} disabled={busy} onChange={v=>update('timeoutSeconds',v??90)}/></label><label>Retry <InputNumber min={0} max={1} precision={0} value={config.maxRetries} disabled={busy} onChange={v=>update('maxRetries',v??0)}/></label></Space>
 <Space wrap><label>سقف هزینه (قیمت‌گذاری پذیرفته نشده) <Input maxLength={24} value={config.maxCostPerRequest??''} disabled={busy} onChange={e=>update('maxCostPerRequest',e.target.value||null)}/></label><label>حد تأخیر ms <InputNumber min={1} max={300000} precision={0} value={config.maxLatencyMs} disabled={busy} onChange={v=>update('maxLatencyMs',v)}/></label></Space>
 <Space wrap>{(['enabled','localOnly','requireJson','requireTools','requireVision'] as const).map(k=><Checkbox key={k} checked={config[k]} disabled={busy} onChange={e=>update(k,e.target.checked)}>{k}</Checkbox>)}</Space>
 <Space wrap><Button loading={busy} onClick={()=>void prepare()}>پیش‌نمایش تغییر</Button>{undo&&<Button disabled={busy} onClick={()=>{setPreview(undo);setConfirmed(false)}}>پیش‌نمایش بازگشت</Button>}</Space></>}
 {error&&<Alert type="error" showIcon message={error}/>} {notice&&<Alert type="success" message={notice}/>}
 <Modal title="بازبینی تغییر نسخه مسیر" open={preview!==null} onCancel={()=>{if(!busy){setPreview(null);setConfirmed(false)}}} footer={null} destroyOnHidden>
 {preview&&<Space direction="vertical" style={{width:'100%'}}><Typography.Text>Revision: {preview.before.stamp.revision} · {preview.action}</Typography.Text><Table size="small" pagination={false} rowKey="field" scroll={{x:400}} dataSource={changedFields(preview.before.config,preview.proposed)} columns={[{title:'فیلد',dataIndex:'field'},{title:'قبل',dataIndex:'before',render:v=>String(v??'—')},{title:'بعد',dataIndex:'after',render:v=>String(v??'—')}]}/><Checkbox checked={confirmed} disabled={busy} onChange={e=>setConfirmed(e.target.checked)}>تغییر دقیق نسخه و اثر آن را بررسی کردم.</Checkbox><Button type="primary" disabled={!confirmed||busy} loading={busy} onClick={()=>{if(!canApply(preview,confirmed,Date.now())){setError('رسید منقضی شده است.');setPreview(null);return}void apply()}}>ثبت نسخه</Button></Space>}
 </Modal></Space></Card>
}
