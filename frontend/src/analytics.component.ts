import {CurrencyPipe, DatePipe, DecimalPipe} from '@angular/common';
import {HttpClient, HttpErrorResponse, HttpHeaders, HttpParams} from '@angular/common/http';
import {ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, inject, input, signal} from '@angular/core';
import {takeUntilDestroyed} from '@angular/core/rxjs-interop';
import {FormsModule} from '@angular/forms';
import {MatButtonModule} from '@angular/material/button';
import {Subject, catchError, finalize, map, of, switchMap, tap} from 'rxjs';
import {DashboardChart} from './dashboard-chart';

type Totals={netSales:number;netCost:number;grossProfit:number;bookedExpenses:number;operatingProfit:number;
 recordedReceipts:number;grossMarginPct:number|null;postedSales:number};
type Point={date:string;netSales:number;grossProfit:number;operatingProfit:number;recordedReceipts:number;bookedExpenses:number};
type Dimension={id?:number;key?:string;label:string;code?:string|null;netSales:number;netCost:number;grossProfit:number;grossMarginPct:number|null};
type Period={from:string;through:string};
type Forecast={month:string;sample:{month:string;netSales:number;operatingProfit:number;postedSales:number}[];netSales:number|null;
 operatingProfit:number|null;method:string;reason:string|null;
 quality:{testedMonths:number;netSalesMae:number|null;naiveNetSalesMae:number|null;operatingProfitMae:number|null;naiveOperatingProfitMae:number|null;note:string}};
type CashPoint={date:string|null;customerReceipts:number;customerRefunds:number;supplierRefunds:number;
  supplierPayments:number;expenseDisbursements:number;netRecorded:number};
type StockForecast={sku:string;product:string;sellable:number;observed28DayUnits:number;
 estimated14DayUnits:number;daysCover:number;observedLowWeek:number;observedHighWeek:number};
type Valuation={asOfDate:string;valueAmount:number;sourceReference:string;recordedBy:string;recordedAt:string};
type Inputs={openingValuation:Valuation|null;closingValuation:Valuation|null;canRecord:boolean;openingValuationDate:string;closingValuationDate:string};
type HealthFactor={label:string;value:number|null;unit:string;method:string;reason:string|null;points:number|null;maxPoints:number};
type BusinessHealth={score:number|null;reason:string;factors:HealthFactor[]};
type Overview={days:number;period:Period;previousPeriod:Period;totals:Totals;previous:Totals;trend:Point[];products:Dimension[];
 customers:Dimension[];categories:Dimension[];forecast:Forecast;health:BusinessHealth;
 cashFlow:{totals:CashPoint;points:CashPoint[];coverage:string};inventoryForecast:StockForecast[];inputs:Inputs};
type Dim='products'|'customers'|'categories';
type Days=7|30|90;

@Component({
 selector:'crm-analytics',
 imports:[CurrencyPipe,DatePipe,DecimalPipe,FormsModule,MatButtonModule,DashboardChart],
 templateUrl:'./analytics.component.html',
 styleUrl:'./analytics.component.css',
 changeDetection:ChangeDetectionStrategy.OnPush,
})
export class AnalyticsComponent implements OnInit{
 readonly token=input.required<string>();
 readonly editable=input(true);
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
 readonly cashPoints=computed(()=>this.overview()?.cashFlow.points??[]);
 readonly cashSeries=computed(()=>[
  {name:'Recorded cash in',data:this.cashPoints().map(p=>p.customerReceipts+p.supplierRefunds)},
  {name:'Recorded cash out',data:this.cashPoints().map(p=>p.customerRefunds+p.supplierPayments+p.expenseDisbursements)},
 ]);
 readonly inputKind=signal<'expense'|'valuation'|null>(null);
 readonly inputError=signal('');
 readonly inputNotice=signal('');
 readonly saving=signal(false);
 bookedExpenseReference='';
 expenseDate='';
 expenseAmount='';
 expenseReference='';
 expenseVerified=false;
 valuationDate='';
 valuationAmount='';
 valuationReference='';
 valuationVerified=false;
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
 changeDays(days:Days){
  this.inputKind.set(null);this.inputError.set('');this.days.set(days);this.loadRequests.next(days);
 }

 openInput(kind:'expense'|'valuation'){
  const inputs=this.overview()?.inputs;
  if(!inputs?.canRecord||this.saving())return;
  this.inputError.set('');this.inputNotice.set('');
  if(kind==='expense'){
   this.bookedExpenseReference='';this.expenseDate=this.overview()!.period.through;this.expenseAmount='';this.expenseReference='';this.expenseVerified=false;
  }else{
   this.valuationDate=!inputs.closingValuation?inputs.closingValuationDate:inputs.openingValuationDate;
   this.valuationAmount='';this.valuationReference='';this.valuationVerified=false;
  }
  this.inputKind.set(kind);
 }

 validInput(){
  const amount=this.inputKind()==='expense'?this.expenseAmount:this.valuationAmount;
  if(!/^\d{1,17}(?:\.\d{1,2})?$/.test(amount.trim()))return false;
  if(this.inputKind()==='expense')return !!this.bookedExpenseReference.trim()
    &&!!this.expenseDate&&Number(amount)>0&&!!this.expenseReference.trim()&&this.expenseVerified;
  return !!this.valuationDate&&!!this.valuationReference.trim()&&this.valuationVerified;
 }

 saveInput(){
  const edit=this.inputKind();
  if(!edit||!this.validInput()||!this.overview()?.inputs.canRecord||this.saving())return;
  this.inputError.set('');this.saving.set(true);
  const payload=edit==='expense'
   ? {expenseReference:this.bookedExpenseReference.trim(),paidDate:this.expenseDate,amount:this.expenseAmount.trim(),reference:this.expenseReference.trim(),
       paymentAlreadySent:this.expenseVerified}
   : {asOfDate:this.valuationDate,valueAmount:this.valuationAmount.trim(),sourceReference:this.valuationReference.trim(),
       actualCostVerified:this.valuationVerified};
  this.http.post('/api/analytics/'+(edit==='expense'?'expense-disbursements':'inventory-valuations'),payload,{
   headers:new HttpHeaders({Authorization:'Bearer '+this.token()}),
  }).pipe(takeUntilDestroyed(this.destroy),finalize(()=>this.saving.set(false))).subscribe({
   next:()=>{
    this.inputNotice.set(edit==='expense'?'Expense payment recorded. No money was sent.':'Verified inventory valuation recorded.');
    this.inputKind.set(null);this.loadRequests.next(this.days());
   },
   error:(err:HttpErrorResponse)=>this.inputError.set(typeof err.error?.detail==='string'?err.error.detail:'The record could not be saved. Check inputs and retry.'),
  });
 }
}
