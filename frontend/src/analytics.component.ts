import {CurrencyPipe, DatePipe, DecimalPipe} from '@angular/common';
import {HttpClient, HttpHeaders, HttpParams} from '@angular/common/http';
import {ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, inject, input, signal} from '@angular/core';
import {takeUntilDestroyed} from '@angular/core/rxjs-interop';
import {MatButtonModule} from '@angular/material/button';
import {Subject, catchError, map, of, switchMap, tap} from 'rxjs';
import {DashboardChart} from './dashboard-chart';

type Totals={netSales:number;netCost:number;grossProfit:number;bookedExpenses:number;operatingProfit:number;
 recordedReceipts:number;grossMarginPct:number|null;postedSales:number};
type Point={date:string;netSales:number;grossProfit:number;operatingProfit:number;recordedReceipts:number;bookedExpenses:number};
type Dimension={id?:number;key?:string;label:string;code?:string|null;netSales:number;netCost:number;grossProfit:number;grossMarginPct:number|null};
type Period={from:string;through:string};
type Forecast={month:string;sample:{month:string;netSales:number;operatingProfit:number;postedSales:number}[];netSales:number|null;
 operatingProfit:number|null;method:string;reason:string|null};
type HealthFactor={label:string;value:number|null;unit:string;method:string;reason:string|null};
type BusinessHealth={score:number|null;reason:string;factors:HealthFactor[]};
type Overview={days:number;period:Period;previousPeriod:Period;totals:Totals;previous:Totals;trend:Point[];products:Dimension[];
 customers:Dimension[];categories:Dimension[];forecast:Forecast;health:BusinessHealth};
type Dim='products'|'customers'|'categories';
type Days=7|30|90;

@Component({
 selector:'crm-analytics',
 imports:[CurrencyPipe,DatePipe,DecimalPipe,MatButtonModule,DashboardChart],
 templateUrl:'./analytics.component.html',
 styleUrl:'./analytics.component.css',
 changeDetection:ChangeDetectionStrategy.OnPush,
})
export class AnalyticsComponent implements OnInit{
 readonly token=input.required<string>();
 readonly profitMode=input(false);
 readonly dark=input(false);
 readonly days=signal<Days>(30);
 readonly dimension=signal<Dim>('products');
 readonly overview=signal<Overview|null>(null);
 readonly loading=signal(false);
 readonly error=signal('');
 readonly dayOptions:Days[]=[7,30,90];
 readonly data= computed(()=>this.overview()?.trend??[]);
 readonly labels=computed(()=>this.data().map(p=>p.date));
 readonly cashSeries=computed(()=>[
  {name:'Recorded customer receipts',data:this.data().map(p=>p.recordedReceipts)},
  {name:'Booked operating expenses',data:this.data().map(p=>p.bookedExpenses)},
 ]);
 readonly profitSeries=computed(()=>[
  {name:'Net sales',data:this.data().map(p=>p.netSales)},
  {name:'Gross profit',data:this.data().map(p=>p.grossProfit)},
  {name:'Operating profit',data:this.data().map(p=>p.operatingProfit)},
 ]);
 readonly dimensionLabel=computed(()=>({products:'product',customers:'customer',categories:'category'})[this.dimension()]);
 readonly rows=computed(()=>this.overview()?.[this.dimension()]??[]);
 readonly revenueChange=computed(()=>{
  const view=this.overview();
  return view&&view.previous.netSales>0 ? 100*(view.totals.netSales-view.previous.netSales)/view.previous.netSales : null;
 });
 private loadRequests=new Subject<Days>();
 private http=inject(HttpClient);
 private destroy=inject(DestroyRef);

 constructor(){
  this.loadRequests.pipe(
   tap(()=>{this.loading.set(true);this.overview.set(null);this.error.set('');}),
   switchMap(days=>this.http.get<Overview>('/api/analytics',{
     headers:new HttpHeaders({Authorization:'Bearer '+this.token()}),params:new HttpParams().set('days',days),
   }).pipe(map(value=>({value,error:''})),catchError(()=>of({value:null,error:'Unable to load analytics. Please retry.'})))),
   takeUntilDestroyed(this.destroy),
  ).subscribe(result=>{this.overview.set(result.value);this.error.set(result.error);this.loading.set(false);});
 }
 ngOnInit(){ this.changeDays(30); }
 changeDays(days:Days){this.days.set(days);this.loadRequests.next(days);}
}
