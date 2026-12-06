export type Days=7|30|90;
export interface Metric{value:number|null;previous:number|null;changePct:number|null}
export interface Point{date:string;revenue:number;grossProfit:number;netProfit:number;collections:number;orders:number;expenses:number;stockDelta:number}
export interface Overview{days:Days;asOf:string;kpis:Record<string,Metric>;trend:Point[];funnel:{label:string;value:number}[];topProducts:{label:string;revenue:number;profit:number;quantity:number}[];debtors:{label:string;value:number}[];stockRisks:{label:string;sku:string;quantity:number;reorderLevel:number;daysCover:number|null}[];activity:{type:string;label:string;at:string}[];alerts:{severity:string;title:string;detail:string}[];coverage:{invoices:boolean;customerGrowth:boolean};customerGrowth:{points:{date:string;count:number|null}[];earliestDatedRecord:string|null;undatedRecords:number;datedNewCustomers:number;note:string}}
const inr=new Intl.NumberFormat('en-IN',{currency:'INR',style:'currency',minimumFractionDigits:0,maximumFractionDigits:2});
const decimal=new Intl.NumberFormat('en-IN',{maximumFractionDigits:1});
const dayFormatter=new Intl.DateTimeFormat('en-IN',{day:'numeric',month:'short',timeZone:'Asia/Kolkata'});
export function rupees(value:number|null|undefined){return typeof value==='number'&&Number.isFinite(value)?inr.format(value):'Unavailable'}
export function deltaLabel(value:number|null|undefined){return typeof value==='number'&&Number.isFinite(value)?(value>0?'+':'')+decimal.format(value)+'%':null}
export function shortDate(iso:string){const d=new Date(iso);return Number.isFinite(+d)?dayFormatter.format(d):'Date unavailable'}
export function totals(trend:Point[]){return trend.reduce((t,r)=>({revenue:t.revenue+r.revenue,netProfit:t.netProfit+r.netProfit,collections:t.collections+r.collections,orders:t.orders+r.orders,expenses:t.expenses+r.expenses}),{revenue:0,netProfit:0,collections:0,orders:0,expenses:0})}

/** SVG points for a period sparklines. Do not draw a flat or missing series as growth. */
export function relativeTrendPoints(values:readonly number[]):string|null {
 if(values.length<2||values.some(x=>!Number.isFinite(x)))return null;
 const min=Math.min(...values),max=Math.max(...values),spread=max-min;
 if(spread<=0||!Number.isFinite(spread))return null;
 return values.map((v,i)=>`${(3+66*i/(values.length-1)).toFixed(1)},${(28-24*(v-min)/spread).toFixed(1)}`).join(' ');
}
