export const ROOT = '/api/v1/assemblies'
export const MATERIAL = '/api/v1/materials'
export const SCENARIO = '/api/v1/scenarios'
export const bases = {MIN:'کمینه', MAX:'بیشینه', AVERAGE:'میانگین', MEDIAN:'میانه'}
export const priceTypes = {RETAIL:'خرده‌فروشی', WHOLESALE:'عمده‌فروشی', CONTRACTOR:'پیمانکار', FACTORY_GATE:'درب کارخانه', MARKET_QUOTE:'استعلام بازار', OFFICIAL_INDEX:'شاخص رسمی'}
export type Assembly = {id:string;code:string;nameFa:string;nameEn?:string|null;category:string;outputUnitCode:string;description?:string|null;active:boolean;metadata:Record<string,unknown>}
export type Component = {id:string;materialItemId:string;variantId?:string|null;quantity:string;wasteFactor:string;unitCode:string;priceBasis:string;sortOrder:number;note?:string|null}
export type Definition = {assemblyId:string;code:string;nameFa:string;category:string;outputUnitCode:string;active:boolean;description?:string|null;components:Component[]}
export type Revision = {revision:string|null;definitionJson:string|null;historical:boolean;available:boolean}
export type Material = {id:string;code:string;nameFa:string;unitCode:string;active:boolean}
export type Variant = {id:string;brand?:string;model?:string;grade?:string;manufacturer?:string;active:boolean}
export type Unit = {code:string;dimension:string}
export type Summary = {id:string;assemblyId:string;requestedQuantity:string;outputUnitCode:string;priceType:string;currencyCode:string;province:string|null;city:string|null;unitCost:string;totalCost:string;algorithmVersion:string;status:string;calculatedBy:string;calculatedAt:string}
export type EstimateLine = {id:string;assemblyComponentId:string;materialItemId:string;variantId:string|null;aggregateId:string|null;baseQuantity:string;wasteFactor:string;effectiveQuantity:string;unitCode:string;unitPrice:string;lineTotal:string;priceBasis:string;sourceSampleCount:number;sourcePeriodStart:string|null;sourcePeriodEnd:string|null}
export type Detail = {summary:Summary;lines:EstimateLine[]}
export type History = {items:Summary[];page:number;hasNext:boolean}
export type Lineage = {estimateId:string;recalculatedFromId:string|null;algorithmVersion:string}
export type CompareLine = {componentId:string;change:string;beforeMaterialId:string|null;afterMaterialId:string|null;beforeVariantId:string|null;afterVariantId:string|null;beforeAggregateId:string|null;afterAggregateId:string|null;beforeUnit:string|null;afterUnit:string|null;beforeQuantity:string|null;afterQuantity:string|null;beforeUnitPrice:string|null;afterUnitPrice:string|null;beforePriceBasis:string|null;afterPriceBasis:string|null;beforeTotal:string|null;afterTotal:string|null;delta:string}
export type Comparison = {beforeEstimateId:string;afterEstimateId:string;assemblyId:string;currency:string;outputUnit:string;beforeAlgorithm:string;afterAlgorithm:string;beforeQuantity:string;afterQuantity:string;beforeTotal:string;afterTotal:string;totalDelta:string;beforeUnitCost:string;afterUnitCost:string;unitCostDelta:string;lines:CompareLine[]}
export type Scenario = {id:string;code:string;nameFa:string;active:boolean;status:string}
export type ScenarioItem = {id:string;assemblyId:string;enabled:boolean;quantity:number}
export type Snapshot = {id:string;calculatedAt:string;currencyCode:string;lines:{id:string;assemblyId:string;assemblyEstimateId:string}[]}
export function normalized(input:string){return input.replace(/[۰-۹]/g,c=>String(c.charCodeAt(0)-1776)).replace(/[٠-٩]/g,c=>String(c.charCodeAt(0)-1632)).replace(/٫/g,'.').trim()}
// No Number conversion for quantities, waste or money; server BigDecimal is authoritative.
export function decimal(input:string, waste=false):string {
  const v=normalized(input)
  if(!/^\d{1,14}(?:\.\d{1,6})?$/.test(v)) throw Error('مقدار باید حداکثر ۱۴ رقم صحیح و ۶ رقم اعشار داشته باشد.')
  const [a,b='']=v.split('.'); const n=BigInt(a)*1000000n+BigInt(b.padEnd(6,'0'))
  if(waste ? n>10000000n : n===0n) throw Error(waste?'ضریب پرت باید بین صفر و ۱۰ باشد.':'مقدار باید مثبت باشد.')
  return v
}
export function integer(input:string){const v=normalized(input);if(!/^\d{1,10}$/.test(v)||Number(v)>2147483647)throw Error('ترتیب نامعتبر است.');return Number(v)}
export function definition(r:Revision|undefined,id:string):Definition|null {
  if(!r?.available||!r.definitionJson)return null
  const d=JSON.parse(r.definitionJson) as Definition
  if(d.assemblyId!==id||!Array.isArray(d.components))throw Error('تعریف نامعتبر است.')
  return d
}
export function exactNumber(v:string|null|undefined){if(v==null)return '—';const [a,b]=v.split('.');return a.replace(/\B(?=(\d{3})+(?!\d))/g,',')+(b===undefined?'':'.'+b)}
export function csvCell(v:unknown){const raw=String(v??''); const clean=/^[\s\uFEFF]*[=+\-@]|^[\t\r\n]/.test(raw)?"'"+raw:raw;return '"'+clean.replace(/"/g,'""')+'"'}
export function reportCsv(d:Detail,r:Revision|undefined,l:Lineage|undefined){
 const s=d.summary; const rows:unknown[][]=[['شناسه برآورد',s.id],['شناسه آنالیز',s.assemblyId],['نسخه تعریف',r?.available?r.revision:'ناموجود'],['نسخه الگوریتم',s.algorithmVersion],['منشأ محاسبه مجدد',l?.recalculatedFromId??'—'],['زمان',s.calculatedAt],['محاسبه‌کننده',s.calculatedBy],['نوع نرخ',s.priceType],['استان',s.province],['شهر',s.city],['ارز',s.currencyCode],['واحد خروجی',s.outputUnitCode],['مقدار',s.requestedQuantity],['هزینه واحد',s.unitCost],['کل',s.totalCost],[],['شناسه جزء','مصالح','گونه','شناسه تجمیع','مقدار پایه','پرت','مقدار مؤثر','واحد','نرخ','مبلغ','مبنا','تعداد نمونه','شروع','پایان']]
 for(const x of d.lines)rows.push([x.assemblyComponentId,x.materialItemId,x.variantId,x.aggregateId,x.baseQuantity,x.wasteFactor,x.effectiveQuantity,x.unitCode,x.unitPrice,x.lineTotal,x.priceBasis,x.sourceSampleCount,x.sourcePeriodStart,x.sourcePeriodEnd])
 return '\uFEFF'+rows.map(row=>row.map(csvCell).join(',')).join('\r\n')
}
