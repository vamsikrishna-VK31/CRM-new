import {A11yModule} from '@angular/cdk/a11y';
import {Component,OnChanges,OnDestroy,Input,inject,signal} from '@angular/core';
import {HttpClient,HttpHeaders} from '@angular/common/http';
import {FormsModule} from '@angular/forms';
import {CurrencyPipe,DatePipe} from '@angular/common';
import {MatButtonModule} from '@angular/material/button';
import {finalize,Subscription} from 'rxjs';
import {AllocationLine,DeliveryAllocation,OrderDeliveryAllocationsComponent} from './order-delivery-allocations.component';
type Sale={id:number;reference:string;customerId:number;productId:number;warehouse:string;quantity:number;subtotal:number;tax:number;total:number;paid:number;credited?:number;postedAt:string};
type Payment={id:number;saleId:number;reference:string;amount:number;method:string;recordedAt:string};
type Page<T>={content:T[];totalElements:number};
@Component({selector:'crm-sales',imports:[FormsModule,CurrencyPipe,DatePipe,MatButtonModule,A11yModule,OrderDeliveryAllocationsComponent],template:`
<article class="panel">
<div class="table-toolbar"><div><h2>{{payments?'Payment history':'Posted sales'}}</h2><small>{{total()}} records</small></div><button mat-button (click)="load()">Refresh</button>@if((payments&&canPay)||(!payments&&canPost)){<button mat-flat-button (click)="open()">{{payments?'Record cash payment':'Post sale'}}</button>}</div>
@if(error()){<p class="error alert" role="alert">{{error()}}</p>}
@if(loading()){<p class="empty" role="status">Loading transactions…</p>} @else {
<div class="table-scroll" tabindex="0" aria-label="Scrollable records">@if(payments){<table><thead><tr><th>Reference</th><th>Sale ID</th><th>Method</th><th>Amount</th><th>Date</th><th>Receipt</th></tr></thead><tbody>@for(p of receipts();track p.id){<tr><td>{{p.reference}}</td><td>{{p.saleId}}</td><td>{{p.method}}</td><td>{{p.amount|currency:'INR'}}</td><td>{{p.recordedAt|date:'medium':'+0530'}}</td><td>@if(p.method==='CASH'){<button mat-button type="button" [disabled]="downloadingReceipt()!==null" [attr.aria-label]="'Download cash receipt '+p.reference" (click)="downloadReceipt(p)">{{downloadingReceipt()===p.id?'Downloading…':'Download PDF'}}</button>}@else{<span class="muted">Historical payment</span>}</td></tr>}</tbody></table>} @else {<table><thead><tr><th>Reference</th><th>Customer ID</th><th>Product ID</th><th>Warehouse</th><th>Qty</th><th>Tax</th><th>Total</th><th>Paid</th><th>Credits</th><th>Outstanding</th><th>Action</th></tr></thead><tbody>@for(s of sales();track s.id){<tr><td>{{s.reference}}</td><td>{{s.customerId}}</td><td>{{s.productId}}</td><td>{{s.warehouse}}</td><td>{{s.quantity}}</td><td>{{s.tax|currency:'INR'}}</td><td>{{s.total|currency:'INR'}}</td><td>{{s.paid|currency:'INR'}}</td><td>{{(s.credited??0)|currency:'INR'}}</td><td>{{outstanding(s)|currency:'INR'}}</td><td>@if(canPay){<button mat-button [disabled]="outstanding(s)<=0" (click)="open(s.id)">Record cash payment</button>}@else{<span class="muted">View only</span>}</td></tr>}</tbody></table>}</div>
@if(total()===0){<div class="empty">No transactions yet.</div>}
}
<div class="pager"><button mat-button [disabled]="page()===0||loading()" (click)="move(-1)">Previous</button><span>Page {{page()+1}}</span><button mat-button [disabled]="(page()+1)*25>=total()||loading()" (click)="move(1)">Next</button></div>
</article>
@if(editing()){<div class="modal-backdrop"><section class="panel modal" role="dialog" aria-modal="true" aria-label="Record transaction" cdkTrapFocus [cdkTrapFocusAutoCapture]="true" (keydown.escape)="!busy()&&editing.set(false)"><h2>{{payMode()?'Record cash payment':'Post sale'}}</h2><p>Posted transactions cannot be edited in this workspace.</p><form (ngSubmit)="save()"><div class="fields">
<label>Unique reference<input name="reference" [(ngModel)]="reference" required maxlength="80"></label>
@if(payMode()){<label>Sale ID<input name="saleId" type="number" min="1" [(ngModel)]="saleId" required></label><label>Amount (INR)<input name="amount" type="number" min="0.01" step="0.01" [(ngModel)]="amount" required></label><p>Method: <strong>Cash</strong></p>}
@else {<label>Customer ID<input name="customerId" type="number" min="1" [(ngModel)]="customerId" required></label><label>Product ID<input name="productId" type="number" min="1" [ngModel]="productId" (ngModelChange)="productId=$event; updateAllocationLines()" required></label><label>Warehouse<input name="warehouse" [ngModel]="warehouse" (ngModelChange)="warehouse=$event; updateAllocationLines()" required maxlength="80"></label><label>Quantity<input name="quantity" type="number" min="1" step="1" [ngModel]="quantity" (ngModelChange)="quantity=$event; updateAllocationLines()" required></label>}
</div>@if(!payMode()&&allocationLines().length){
  <crm-order-delivery-allocations [token]="token" [lines]="allocationLines()" [directWarehouse]="warehouse.trim()" (checked)="directAllocations.set($event)"/>
}@if(error()){<p class="error" role="alert">{{error()}}</p>}<div class="form-actions"><button mat-button type="button" [disabled]="busy()" (click)="editing.set(false)">Cancel</button><button mat-flat-button type="submit" [disabled]="busy()||(!payMode()&&directAllocations()===null)">{{busy()?'Saving…':'Confirm transaction'}}</button></div></form></section></div>}
`})
export class SalesComponent implements OnChanges,OnDestroy {
 @Input({required:true}) token=''; @Input() payments=false; @Input() canPost=true; @Input() canPay=true;
 private http=inject(HttpClient);private read?:Subscription;private write?:Subscription;private downloadRequest?:Subscription;
 sales=signal<Sale[]>([]);receipts=signal<Payment[]>([]);total=signal(0);page=signal(0);loading=signal(false);busy=signal(false);editing=signal(false);payMode=signal(false);error=signal('');
 allocationLines=signal<AllocationLine[]>([]);
 directAllocations=signal<DeliveryAllocation[]|null>(null);
 updateAllocationLines(){
  const next=this.productId, qty=this.quantity;
  this.directAllocations.set(null);
  this.allocationLines.set(next!==null && Number.isSafeInteger(next) && next>0 && Number.isSafeInteger(qty)&& qty>=1&&qty<=1_000_000_000&&!!this.warehouse.trim()
     ?[{id:1,productId:next,productName:'Sale product #'+next,quantity:qty}]:[]);
 }
 reference='';saleId:number|null=null;customerId:number|null=null;productId:number|null=null;warehouse='';quantity=1;amount:number|null=null;
 outstanding(s:Sale){return Math.max(0,Math.round((s.total-s.paid-(s.credited??0))*100)/100)}
 private headers(){return new HttpHeaders({Authorization:'Bearer '+this.token})}
 ngOnChanges(){this.page.set(0);this.editing.set(false);this.load()}
 ngOnDestroy(){this.read?.unsubscribe();this.write?.unsubscribe();this.downloadRequest?.unsubscribe()}
 load(){this.read?.unsubscribe();this.loading.set(true);this.error.set('');const suffix='?page='+this.page()+'&size=25';if(this.payments){this.read=this.http.get<Page<Payment>>('/api/payments'+suffix,{headers:this.headers()}).subscribe({next:r=>{this.receipts.set(r.content);this.total.set(r.totalElements);this.loading.set(false)},error:()=>this.failedLoad()})}else{this.read=this.http.get<Page<Sale>>('/api/sales'+suffix,{headers:this.headers()}).subscribe({next:r=>{this.sales.set(r.content);this.total.set(r.totalElements);this.loading.set(false)},error:()=>this.failedLoad()})}}
 readonly downloadingReceipt=signal<number|null>(null);
 downloadReceipt(payment:Payment){
  if(payment.method!=='CASH'||this.downloadingReceipt()!==null)return;
  this.downloadingReceipt.set(payment.id);this.error.set('');
  this.downloadRequest=this.http.get('/api/payments/'+payment.id+'/receipt',{headers:this.headers(),responseType:'blob'})
    .pipe(finalize(()=>this.downloadingReceipt.set(null))).subscribe({
      next:pdf=>{
        const url=URL.createObjectURL(pdf), anchor=document.createElement('a');
        anchor.href=url;anchor.download='cash-receipt-'+payment.id+'.pdf';
        document.body.appendChild(anchor);
        try{anchor.click()}finally{anchor.remove();setTimeout(()=>URL.revokeObjectURL(url),1000)}
      },
      error:()=>this.error.set('Unable to download the cash receipt. Refresh and try again.')
    });
 }
 private failedLoad(){this.loading.set(false);this.error.set('Unable to load transactions.')}
 move(n:number){this.page.update(v=>Math.max(0,v+n));this.load()}
 open(id?:number){this.payMode.set(this.payments||id!==undefined);this.saleId=id??null;this.reference='';this.customerId=null;this.productId=null;this.warehouse='';this.quantity=1;this.amount=null;this.error.set('');this.updateAllocationLines();this.editing.set(true)}
 save(){if(this.busy()||!this.reference.trim()||(!this.payMode()&&this.directAllocations()===null))return;const pay=this.payMode();if(pay?(!Number.isInteger(this.saleId)||!this.amount||this.amount<=0):(!Number.isInteger(this.customerId)||!Number.isInteger(this.productId)||!Number.isInteger(this.quantity)||this.quantity<1||!this.warehouse.trim())){this.error.set('Enter valid transaction details.');return}this.busy.set(true);this.error.set('');const url=pay?'/api/sales/'+this.saleId+'/payments':'/api/sales';const body=pay?{reference:this.reference,amount:this.amount,method:'CASH'}:{reference:this.reference,customerId:this.customerId,productId:this.productId,warehouse:this.warehouse,quantity:this.quantity,allocations:this.directAllocations()?.map(({identityId,quantity})=>({identityId,quantity}))};this.write=this.http.post(url,body,{headers:this.headers()}).subscribe({next:()=>{this.busy.set(false);this.editing.set(false);this.load()},error:e=>{this.busy.set(false);this.error.set(typeof e.error?.detail==='string'?e.error.detail:e.status===409?'Transaction conflicts with existing records, available stock or outstanding balance.':'Unable to record transaction. Verify details before retrying.')}})}
}
