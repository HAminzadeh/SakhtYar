import {useEffect,useState} from 'react'
import {Alert,Button,Card,Select,Space} from 'antd'
import {api} from '../../api/client'
import {useAuth} from '../../auth/AuthProvider'
import {AiPlaygroundPanel} from '../../ui/AiPlaygroundPanel'
export function PlaygroundSafetyPanel(){const {user,hasPermission}=useAuth();if(user?.role!=='ADMIN'||!hasPermission('AI_MANAGE'))return null;return <Playground key={`${user.id}:${user.permissions.slice().sort().join(',')}`}/>}
function Playground(){
 const [live,setLive]=useState(false),[failure,setFailure]=useState('NONE'),[result,setResult]=useState<Record<string,unknown>|null>(null),[busy,setBusy]=useState(false),[error,setError]=useState('');
 useEffect(()=>{let active=true;api<{liveConfigured:boolean}>('/api/v1/admin/ai/playground/capability').then(r=>{if(active)setLive(r.liveConfigured===true)}).catch(()=>{if(active)setLive(false)});return ()=>{active=false}},[]);
 const run=async()=>{setBusy(true);setError('');setResult(null);try{setResult(await api<Record<string,unknown>>('/api/v1/admin/ai/playground/fixture',{method:'POST',body:JSON.stringify({failure})}))}catch{setError('Fixture در دسترس نیست.')}finally{setBusy(false)}};
 return <Space direction="vertical" style={{width:'100%'}} dir="rtl"><Card title="آزمایشگاه مصنوعی مستقل"><Alert type="info" message="ورودی ثابت مصنوعی است؛ نتیجه شاخص کیفیت مدل واقعی یا مجوز انتشار نیست. هیچ مدل خارجی یا داده پرونده استفاده نمی‌شود."/><Space wrap><Select aria-label="حالت Fixture" disabled={busy} value={failure} onChange={v=>{setFailure(v);setResult(null)}} options={['NONE','TRANSIENT_ONCE','TIMEOUT','INVALID_SCHEMA'].map(value=>({value,label:value}))}/><Button loading={busy} onClick={()=>void run()}>اجرای Fixture</Button></Space>{error&&<Alert type="error" message={error}/>} {result&&<pre style={{whiteSpace:'pre-wrap',overflowWrap:'anywhere'}}>{JSON.stringify(result,null,2)}</pre>}</Card>{live?<AiPlaygroundPanel/>:<Alert type="warning" message="آزمایشگاه مدل واقعی غیرفعال است؛ فعال‌سازی فقط با تنظیم اپراتور و سیاست Gateway."/>}</Space>
}
