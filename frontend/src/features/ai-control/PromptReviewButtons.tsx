import {useState} from 'react'
import {Alert,Button,Checkbox,Modal,Space,Typography} from 'antd'
import {api} from '../../api/client'
import {useAuth} from '../../auth/AuthProvider'
type Meta={id:string;version:number;hash:string;status:string}
type Review={candidate:Meta;active:Meta|null;action:'STAGE'|'PUBLISH';receipt:{expiresAt:number;signature:string}}
type Props={promptId:string;versionId:string;status:string;onChanged:()=>void};
export function PromptReviewButtons(props:Props){const {user,hasPermission}=useAuth();if(user?.role!=='ADMIN'||!hasPermission('AI_MANAGE'))return null;return <PromptReview key={`${user.id}:${user.permissions.slice().sort().join(',')}:${props.versionId}:${props.status}`} {...props}/>}
function PromptReview({promptId,versionId,status,onChanged}:Props){
 const [review,setReview]=useState<Review|null>(null),[checked,setChecked]=useState(false),[busy,setBusy]=useState(false),[error,setError]=useState('');
 const action=status==='STAGING'?'PUBLISH':status==='DRAFT'||status==='ARCHIVED'?'STAGE':null;
 if(!action||!versionId)return null;
 const path=`/api/v1/admin/ai/prompts/${encodeURIComponent(promptId)}/versions/${encodeURIComponent(versionId)}`;
 const prepare=async()=>{setBusy(true);setError('');setChecked(false);try{const r=await api<Review>(`${path}/review?action=${action}`);if(r.candidate.id!==versionId||r.action!==action)throw Error();setReview(r)}catch{setError('نسخه قابل بازبینی نیست.')}finally{setBusy(false)}};
 const apply=async()=>{if(!review||!checked||busy)return;if(review.receipt.expiresAt<=Math.floor(Date.now()/1000)){setReview(null);setError('رسید منقضی شده است.');return}setBusy(true);setError('');try{await api(`${path}/${review.action.toLowerCase()}`,{method:'POST',body:JSON.stringify({expectedHash:review.candidate.hash,expectedActiveId:review.active?.id??null,confirmed:true,receipt:review.receipt})});setReview(null);setChecked(false);onChanged()}catch{setError('نسخه تغییر کرده یا مجوز/رسید معتبر نیست.');setReview(null);onChanged()}finally{setBusy(false)}};
 return <Space direction="vertical"><Button size="small" loading={busy} onClick={()=>void prepare()}>{action==='PUBLISH'?'بازبینی انتشار':'بازبینی Stage'}</Button>{error&&<Typography.Text type="danger">{error}</Typography.Text>}<Modal title="بازبینی نسخه پرامپت" open={review!==null} onCancel={()=>{if(!busy)setReview(null)}} footer={null} destroyOnHidden>{review&&<Space direction="vertical" style={{width:'100%'}}><Alert type="warning" message="مقایسه فقط متادیتا و هش است؛ متن خام پرامپت در این مسیر نمایش داده نمی‌شود. نسخه را پیش از تأیید بررسی کنید."/><Typography.Text>نسخه فعال: {review.active?.version??'ندارد'}</Typography.Text><Typography.Text copyable style={{overflowWrap:'anywhere'}}>{review.active?.hash??'—'}</Typography.Text><Typography.Text>نسخه پیشنهادی: {review.candidate.version}</Typography.Text><Typography.Text copyable style={{overflowWrap:'anywhere'}}>{review.candidate.hash}</Typography.Text><Checkbox checked={checked} disabled={busy} onChange={e=>setChecked(e.target.checked)}>نسخه و هش و اثر تغییر را بررسی کردم.</Checkbox><Button type="primary" disabled={!checked||busy} loading={busy} onClick={()=>void apply()}>تأیید {review.action}</Button></Space>}</Modal></Space>
}
