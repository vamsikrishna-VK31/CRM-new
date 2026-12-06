import {Component,OnDestroy,OnInit,computed,inject,input,output,signal} from '@angular/core';
import {HttpClient,HttpErrorResponse,HttpHeaders} from '@angular/common/http';
import {MatButtonModule} from '@angular/material/button';
import {Subscription} from 'rxjs';
import {DashboardChart} from './dashboard-chart';
import {WorkspaceIcon} from './workspace-icon';
import {isWorkspaceVisible} from './workspace-access';
import {Days,Overview,Point,deltaLabel,rupees,shortDate,totals,relativeTrendPoints} from './dashboard-data';

const metrics=[
 {key:'totalRevenue',label:'Revenue',icon:'chart',tone:'blue'}, {key:'netProfit',label:'Net profit',icon:'chart',tone:'teal'},
 {key:'pendingCollections',label:'Pending collections',icon:'wallet',tone:'amber'}, {key:'inventoryValue',label:'Inventory value',icon:'stock',tone:'violet'},
 {key:'grossProfit',label:'Gross profit',icon:'chart',tone:'teal'}, {key:'todaySales',label:'Today’s sales',icon:'chart',tone:'blue'},
 {key:'monthlySales',label:'Monthly sales',icon:'chart',tone:'blue'}, {key:'outstandingInvoices',label:'Outstanding invoices',icon:'note',tone:'amber'}
];
@Component({selector:'crm-owner-dashboard',imports:[DashboardChart,MatButtonModule,WorkspaceIcon],templateUrl:'./dashboard.component.html'})
export class DashboardComponent implements OnInit,OnDestroy {
 readonly token=input.required<string>();
 readonly dark=input(false);
 readonly role=input('');
 readonly selectWorkspace=output<string>();
 private readonly http=inject(HttpClient);
 private request?:Subscription;
 readonly ranges:Days[]=[7,30,90];
 readonly days=signal<Days>(30);readonly data=signal<Overview|null>(null);
 readonly loading=signal(false);readonly error=signal('');readonly showAll=signal(false);
 readonly view=signal<'financial'|'operating'|'inventory'>('financial');
 readonly shownMetrics=computed(()=>this.showAll()?metrics:metrics.slice(0,4));
 readonly dateLabels=computed(()=>this.data()?.trend.map(x=>x.date)??[]);
 readonly sparks=computed(()=>{
  const points=this.data()?.trend??[];
  return {totalRevenue:relativeTrendPoints(points.map(x=>x.revenue)),netProfit:relativeTrendPoints(points.map(x=>x.netProfit)),grossProfit:relativeTrendPoints(points.map(x=>x.grossProfit))};
 });
 spark(key:string){const s=this.sparks();return key==='totalRevenue'||key==='netProfit'||key==='grossProfit'?s[key]:null;}
 readonly priorities=computed(()=>{
  const d=this.data();if(!d)return [];
  const outstanding=d.kpis['outstandingInvoices']?.value;
  const riskCount=d.stockRisks.length;
  return [
   ...(typeof outstanding==='number'&&outstanding>0?[{title:'Unpaid invoices',value:this.metricValue('outstandingInvoices',outstanding),workspace:'Invoices',tone:'amber',icon:'note'}]:[]),
   ...((d.kpis['pendingCollections']?.value??0)>0?[{title:'Payments to collect',value:rupees(d.kpis['pendingCollections'].value),workspace:'Payments',tone:'blue',icon:'wallet'}]:[]),
   ...(riskCount>0?[{title:'Stock risks shown',value:String(riskCount),workspace:'Inventory',tone:'teal',icon:'stock'}]:[]),
  ].filter(item=>this.canOpen(item.workspace));
 });
 readonly series=computed(()=>{
  const values=this.data()?.trend??[]; const pick=(name:string,key:keyof Omit<Point,'date'>)=>({name,data:values.map(v=>v[key])});
  switch(this.view()){
   case 'financial':return [pick('Revenue','revenue'),pick('Net profit','netProfit'),pick('Gross profit','grossProfit')];
   case 'operating':return [pick('Collections','collections'),pick('Expenses','expenses')];
   case 'inventory':return [pick('Posted orders','orders'),pick('Net stock movement','stockDelta')];
  }
 });
 readonly customerGrowthPoints=computed(()=>this.data()?.customerGrowth.points.flatMap(p=>p.count===null?[]:[{date:p.date,count:p.count}])??[]);
 readonly customerGrowthLabels=computed(()=>this.customerGrowthPoints().map(p=>p.date));
 readonly customerGrowthSeries=computed(()=>[{name:'New dated customers',data:this.customerGrowthPoints().map(p=>p.count)}]);
 readonly combined=computed(()=>totals(this.data()?.trend??[]));
 readonly activeTrend=computed(()=>this.series().some(s=>s.data.some(x=>x!==0)));
 readonly funnelMax=computed(()=>Math.max(1,...(this.data()?.funnel.map(x=>x.value)??[])));
 canOpen(workspace:string){return isWorkspaceVisible(this.role(),workspace);}
 readonly rupees=rupees;
 metricValue(key:string,value:number|null|undefined){
  if(key==='outstandingInvoices')return typeof value==='number'&&Number.isFinite(value)?new Intl.NumberFormat('en-IN').format(value):'Unavailable';
  return rupees(value);
 }readonly deltaLabel=deltaLabel;readonly shortDate=shortDate;
 readonly pretty=(value:string)=>value.toLowerCase().replaceAll('_',' ').replace(/^./,x=>x.toUpperCase());
 ngOnInit(){this.load();}
 ngOnDestroy(){this.request?.unsubscribe();}
 setRange(days:Days){if(days===this.days())return;this.days.set(days);this.data.set(null);this.load();}
 load(){
  this.request?.unsubscribe();this.loading.set(true);this.error.set('');
  const headers=new HttpHeaders({Authorization:'Bearer '+this.token()});
  this.request=this.http.get<Overview>('/api/dashboard/overview',{headers,params:{days:this.days()}}).subscribe({
   next:response=>{this.data.set(response);this.loading.set(false);},
   error:(err:HttpErrorResponse)=>{
    this.error.set(err.status===401?'Your session expired. Sign out and sign in again.':err.status===403?'Your role cannot access this dashboard.':'The dashboard could not load. Check the connection and retry.');
    this.loading.set(false);
   }
  });
 }
}
