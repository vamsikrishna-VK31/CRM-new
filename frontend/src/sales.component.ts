import {A11yModule} from '@angular/cdk/a11y';
import {Component,OnChanges,OnDestroy,Input,inject,signal} from '@angular/core';
import {HttpClient,HttpHeaders} from '@angular/common/http';
import {FormsModule} from '@angular/forms';
import {CurrencyPipe,DatePipe} from '@angular/common';
import {MatButtonModule} from '@angular/material/button';
import {finalize,Subscription} from 'rxjs';
import {AllocationLine,DeliveryAllocation,OrderDeliveryAllocationsComponent} from './order-delivery-allocations.component';
type Buyer={id:number,name:string,phone?:string};
type Item={id:number,name:string,sku:string,unitPrice:number,taxRate:number,active:boolean,stockQuantity:number};
type Row={productId:number,label:string,quantity:number,warehouse:string,allocations:{identityId:number,quantity:number}[]};
type Sale={unitPrice:number;id:number;reference:string;customerId:number;productId:number;warehouse:string;quantity:number;subtotal:number;tax:number;total:number;paid:number;credited?:number;postedAt:string};
type Payment={id:number;saleId:number;reference:string;amount:number;method:string;recordedAt:string};
type Page<T>={content:T[];totalElements:number};
@Component({selector:'crm-sales',imports:[FormsModule,CurrencyPipe,DatePipe,MatButtonModule,A11yModule,OrderDeliveryAllocationsComponent],template:`
<article class="panel">
@if(!payments&&receipt();as bill){
 <section class="table-toolbar" aria-label="Last sale">
  <div role="status"><strong>Sale saved · {{bill.reference}}</strong>
  <p>{{bill.customer}} · {{bill.units}} units · {{bill.total/100|currency:'INR'}}</p></div>
  <button mat-flat-button type="button" (click)="printSale()">Print customer receipt</button>
  <button mat-button type="button" (click)="receipt.set(null)">Dismiss</button>
 </section>
}
@if(!payments&&canPost){
<label>Purchase history<select [ngModel]="filterId" (ngModelChange)="history($event)">
<option [ngValue]="null">All customers</option>
@for(b of buyers();track b.id){<option [ngValue]="b.id">{{b.name}} · #{{b.id}} {{b.phone}}</option>}
</select></label>
}
<div class="table-toolbar"><div><h2>{{payments?'Payment history':filterId?'Customer purchases':'Posted sales'}}</h2><small>{{total()}} records</small></div><button mat-button (click)="load()">Refresh</button>@if((payments&&canPay)||(!payments&&canPost)){<button mat-flat-button (click)="open()">{{payments?'Record cash payment':'Post sale'}}</button>}</div>
@if(error()){<p class="error alert" role="alert">{{error()}}</p>}
@if(loading()){<p class="empty" role="status">Loading transactions…</p>} @else {
<div class="table-scroll" tabindex="0" aria-label="Scrollable records">@if(payments){<table><thead><tr><th>Reference</th><th>Sale ID</th><th>Method</th><th>Amount</th><th>Date</th><th>Receipt</th></tr></thead><tbody>@for(p of receipts();track p.id){<tr><td>{{p.reference}}</td><td>{{p.saleId}}</td><td>{{p.method}}</td><td>{{p.amount|currency:'INR'}}</td><td>{{p.recordedAt|date:'medium':'+0530'}}</td><td>@if(p.method==='CASH'){<button mat-button type="button" [disabled]="downloadingReceipt()!==null" [attr.aria-label]="'Download cash receipt '+p.reference" (click)="downloadReceipt(p)">{{downloadingReceipt()===p.id?'Downloading…':'Download PDF'}}</button>}@else{<span class="muted">Historical payment</span>}</td></tr>}</tbody></table>} @else {<table><thead><tr><th>Reference</th><th>Date</th><th>Customer</th><th>Product</th><th>Warehouse</th><th>Qty</th><th>Tax</th><th>Total</th><th>Paid</th><th>Credits</th><th>Outstanding</th><th>Action</th></tr></thead><tbody>@for(s of sales();track s.id){<tr><td>{{s.reference}}</td><td>{{s.postedAt|date:'mediumDate':'+0530'}}</td><td>{{customerName(s.customerId)}}</td><td>{{productName(s.productId)}}</td><td>{{s.warehouse}}</td><td>{{s.quantity}}</td><td>{{s.tax|currency:'INR'}}</td><td>{{s.total|currency:'INR'}}</td><td>{{s.paid|currency:'INR'}}</td><td>{{(s.credited??0)|currency:'INR'}}</td><td>{{outstanding(s)|currency:'INR'}}</td><td>@if(canPay){<button mat-button [disabled]="outstanding(s)<=0" (click)="open(s.id)">Record cash payment</button>}@else{<span class="muted">View only</span>}</td></tr>}</tbody></table>}</div>
@if(total()===0){<div class="empty">No transactions yet.</div>}
}
<div class="pager"><button mat-button [disabled]="page()===0||loading()" (click)="move(-1)">Previous</button><span>Page {{page()+1}}</span><button mat-button [disabled]="(page()+1)*25>=total()||loading()" (click)="move(1)">Next</button></div>
</article>
@if(editing()){<div class="modal-backdrop"><section class="panel modal" role="dialog" aria-modal="true" aria-label="Record transaction" cdkTrapFocus [cdkTrapFocusAutoCapture]="true" (keydown.escape)="!busy()&&editing.set(false)"><h2>{{payMode()?'Record cash payment':'Post sale'}}</h2><p>Posted transactions cannot be edited in this workspace.</p><form (ngSubmit)="save()"><div class="fields">
<label>Unique reference<input name="reference" [(ngModel)]="reference" required maxlength="80"></label>
@if(payMode()){<label>Sale ID<input name="saleId" type="number" min="1" [(ngModel)]="saleId" required></label><label>Amount (INR)<input name="amount" type="number" min="0.01" step="0.01" [(ngModel)]="amount" required></label><p>Method: <strong>Cash</strong></p>}
@else {<label>Customer<select name="customerId" [disabled]="busy()||basket.length>0" [(ngModel)]="customerId">
<option [ngValue]="null">{{canAddCustomer?'New customer':'Choose a customer'}}</option>
@for(b of buyers();track b.id){<option [ngValue]="b.id">{{b.name}} · #{{b.id}} {{b.phone}}</option>}
</select></label>
@if(!customerId&&canAddCustomer){
<label>Customer name<input name="newBuyer" maxlength="180" [(ngModel)]="newBuyer" [disabled]="busy()"></label>
<label>Phone (optional)<input name="phone" maxlength="30" [(ngModel)]="phone" [disabled]="busy()"></label>
<button type="button" mat-button (click)="addBuyer()" [disabled]="busy()||!newBuyer.trim()">Add customer</button>
}
<label>Product<select name="productId" [disabled]="!customerId||busy()" [ngModel]="productId" (ngModelChange)="productId=$event;updateAllocationLines()">
<option [ngValue]="null">Choose product</option>
@for(i of items();track i.id){@if(i.active){<option [ngValue]="i.id">{{i.name}} · {{i.sku}} · {{i.unitPrice|currency:'INR'}} · Stock {{i.stockQuantity}}</option>}}
</select></label><label>Warehouse<input name="warehouse" [ngModel]="warehouse" (ngModelChange)="warehouse=$event; updateAllocationLines()" required maxlength="80"></label><label>Quantity<input name="quantity" type="number" min="1" step="1" [ngModel]="quantity" (ngModelChange)="quantity=$event; updateAllocationLines()" required></label>}
</div>@if(!payMode()&&allocationLines().length){
  <crm-order-delivery-allocations [token]="token" [lines]="allocationLines()" [directWarehouse]="warehouse.trim()" (checked)="directAllocations.set($event)"/>
}@if(!payMode()){
<button mat-button type="button" (click)="addLine()" [disabled]="busy()||!productId||directAllocations()===null">Add to list</button>
<p role="status">
@if(!customerId){Add a customer or select an existing customer.}
@else if(!productId&&!basket.length){Choose a product with available stock.}
@else if(productId&&!warehouse.trim()){Enter the warehouse where this product is stocked.}
@else if(productId&&(!quantity||quantity<1)){Enter a positive quantity.}
@else if(productId&&directAllocations()===null){Check warehouse and stock allocation.}
@else if(productId){Click Add to list before confirming the sale.}
@else if(basket.length){Add another product or confirm the transaction.}
</p><h3>Purchase list</h3>
@for(row of basket;track $index){<div>{{row.label}} × {{row.quantity}} · {{row.warehouse}}
<button mat-button type="button" [disabled]="busy()" (click)="basket.splice($index,1)">Remove</button></div>}
@if(basket.length){<p>Estimated total including tax: {{estimate()|currency:'INR'}}</p>}
}@if(error()){<p class="error" role="alert">{{error()}}</p>}<div class="form-actions"><button mat-button type="button" [disabled]="busy()" (click)="editing.set(false)">Cancel</button><button mat-flat-button type="submit" [disabled]="busy()||(!payMode()&&(!basket.length||!!productId))">{{busy()?'Saving…':'Confirm transaction'}}</button></div></form></section></div>}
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
 @Input() canAddCustomer=false;
 buyers=signal<Buyer[]>([]);items=signal<Item[]>([]);
 filterId:number|null=null;newBuyer='';phone='';basket:Row[]=[];
 private lookups=new Subscription();
 private choices<T extends {id:number}>(path:string,target:{update:(fn:(rows:T[])=>T[])=>void},page=0){
  this.lookups.add(this.http.get<Page<T>>('/api/'+path+'?size=100&page='+page,{headers:this.headers()}).subscribe({
   next:r=>{
    target.update(rows=>[...rows,...r.content.filter(c=>!rows.some(old=>old.id===c.id))]);
    if(r.content.length&&(page+1)*100<r.totalElements)this.choices<T>(path,target,page+1);
   },error:()=>this.error.set('Could not load '+path+'. Reopen Sales to retry.')
  }));
 }
 customerName(id:number){return this.buyers().find(b=>b.id===id)?.name??id}
 productName(id:number){return this.items().find(i=>i.id===id)?.name??id}
 history(id:number|null){this.filterId=id;this.page.set(0);this.load()}
 addBuyer(){
  if(this.busy()||!this.canAddCustomer||!this.newBuyer.trim()||this.customerId)return;
  this.busy.set(true);this.error.set('');
  this.write=this.http.post<Buyer>('/api/customers',{name:this.newBuyer.trim(),phone:this.phone.trim()||null},{headers:this.headers()}).subscribe({
   next:b=>{this.buyers.update(rows=>[b,...rows.filter(old=>old.id!==b.id)]);this.customerId=b.id;this.busy.set(false);this.newBuyer='';this.phone=''},
   error:()=>{this.busy.set(false);this.error.set('Could not add customer. Check the name and phone.')}
  });
 }
 estimate(){return this.basket.reduce((sum,row)=>{
  const i=this.items().find(i=>i.id===row.productId)!;
  return sum+Math.round(i.unitPrice*row.quantity*(100+i.taxRate))/100;
 },0)}
 addLine(){
  const a=this.directAllocations(),i=this.items().find(i=>i.id===this.productId);
  if(!i||!this.customerId||!a||!this.warehouse.trim()||!Number.isSafeInteger(this.quantity)||this.quantity<1||this.basket.length>=50){
   this.error.set('Check quantity and warehouse. Maximum 50 entries.');return;
  }
  this.error.set('');
  this.basket.push({productId:i.id,label:i.name+' · '+i.sku,quantity:this.quantity,warehouse:this.warehouse.trim(),allocations:a.map(({identityId,quantity})=>({identityId,quantity}))});
  this.productId=null;this.quantity=1;this.updateAllocationLines();
 }
 readonly receipt=signal<{customer:string;reference:string;units:number;total:number;lines:(Sale & {label:string})[]}|null>(null);
 printSale(){
  const bill=this.receipt();
  if(!bill)return;
  const tab=window.open('','_blank');
  if(!tab){this.error.set('Allow pop-ups to print the saved sale.');return}
  tab.opener=null;
  const doc=tab.document;
  doc.title='Sale '+bill.reference;
  const append=(parent:HTMLElement,tag:string,value='')=>{
   const node=doc.createElement(tag);node.textContent=value;parent.append(node);return node;
  };
  append(doc.head,'style',`
   body{max-width:720px;margin:auto;padding:20px;font:14px/1.45 system-ui;color:#121c22;overflow-wrap:anywhere}
   h1{font-size:22px}p{margin:5px 0}
   table{width:100%;border-collapse:collapse;margin:1em 0;font-variant-numeric:tabular-nums}
   th,td{border-bottom:1px solid #ccc;text-align:right;vertical-align:top;padding:8px 3px}
   th:first-child,td:first-child{text-align:left;width:36%}small{display:block}
   tr,section{break-inside:avoid}section{text-align:right}button{padding:10px 20px;float:right}
   @media(max-width:420px){body{font-size:11px;padding:6px}}
   @media print{button{display:none}body{padding:0;font-size:10pt}thead{display:table-header-group}}
   @media print and (max-width:90mm){body{font-size:8pt}td,th{padding:4px 1px}}
  `);
  const money=(n:number)=>n.toLocaleString('en-IN',{minimumFractionDigits:2,maximumFractionDigits:2});
  const rows=bill.lines;
  const sum=(key:'subtotal'|'tax')=>rows.reduce((n,l)=>n+Math.round(l[key]*100),0)/100;
  append(doc.body,'button','Print / Save PDF').onclick=()=>tab.print();
  append(doc.body,'h1','Sales receipt');
  append(doc.body,'p',bill.reference+' · '+new Date(rows[0].postedAt).toLocaleString('en-IN',{timeZone:'Asia/Kolkata'})+' IST');
  append(doc.body,'p','Customer: '+bill.customer);
  const table=append(doc.body,'table'),header=append(append(table,'thead'),'tr');
  for(const title of ['Item','Qty','Rate','Tax','Amount'])append(header,'th',title);
  const body=append(table,'tbody');
  for(const line of rows){
   const tr=append(body,'tr');
   append(append(tr,'td',line.label),'small',line.reference);
   for(const value of [String(line.quantity),money(line.unitPrice),money(line.tax),money(line.total)])append(tr,'td',value);
  }
  const summary=append(doc.body,'section');
  append(summary,'p',bill.units+' units · Subtotal ₹'+money(sum('subtotal')));
  append(summary,'p','Tax ₹'+money(sum('tax')));
  append(summary,'h2','Total ₹'+money(bill.total/100));
  append(doc.body,'small','Sale summary only. Payments are recorded separately.');
  tab.focus();
  tab.requestAnimationFrame(()=>tab.print());
 }
 checkout(){
  if(!this.reference.trim()){this.error.set("Enter a unique sale reference.");return}if(this.busy()||!this.customerId||!this.basket.length||this.productId||!this.reference.trim())return;
  const customerId=this.customerId;
  const lines=this.basket.map(({label,...row},i)=>({...row,customerId,reference:this.reference.trim()+(this.basket.length>1?'-'+(i+1):'')}));
  if(lines.some(l=>l.reference.length>80)){this.error.set('Shorten the reference to allow line numbers.');return}
  this.busy.set(true);this.error.set('');
  const reference=this.reference.trim(),customer=String(this.customerName(customerId));
  const labels=new Map(this.basket.map(row=>[row.productId,row.label]));
  this.write=this.http.post<Sale[]>('/api/sales?basket=true',{lines},{headers:this.headers()}).subscribe({
   next:posted=>{
    this.receipt.set({reference,customer,lines:posted.map(row=>({...row,label:labels.get(row.productId)??String(row.productId)})),
      units:posted.reduce((n,row)=>n+row.quantity,0),total:posted.reduce((n,row)=>n+Math.round(row.total*100),0)});
    this.busy.set(false);this.editing.set(false);this.basket=[];this.history(customerId);this.items.set([]);this.choices<Item>('products',this.items)},
   error:e=>{this.busy.set(false);this.error.set(e.error?.detail||'Check stock and the sale reference before retrying.')}
  });
 }
 ngOnChanges(){this.receipt.set(null);
 this.lookups.unsubscribe();this.lookups=new Subscription();this.buyers.set([]);this.items.set([]);this.filterId=null;
 if(!this.payments&&this.canPost){this.choices<Buyer>('customers',this.buyers);this.choices<Item>('products',this.items)}
 this.page.set(0);this.editing.set(false);this.load()}
 ngOnDestroy(){this.lookups.unsubscribe();this.read?.unsubscribe();this.write?.unsubscribe();this.downloadRequest?.unsubscribe()}
 load(){this.read?.unsubscribe();this.loading.set(true);this.error.set('');const suffix='?page='+this.page()+'&size=25';if(this.payments){this.read=this.http.get<Page<Payment>>('/api/payments'+suffix,{headers:this.headers()}).subscribe({next:r=>{this.receipts.set(r.content);this.total.set(r.totalElements);this.loading.set(false)},error:()=>this.failedLoad()})}else{this.read=this.http.get<Page<Sale>>('/api/sales'+suffix+(this.filterId?'&customerId='+this.filterId:''),{headers:this.headers()}).subscribe({next:r=>{this.sales.set(r.content);this.total.set(r.totalElements);this.loading.set(false)},error:()=>this.failedLoad()})}}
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
 open(id?:number){this.payMode.set(this.payments||id!==undefined);this.saleId=id??null;this.reference=this.payMode()?'':'SALE-'+Date.now();this.customerId=this.filterId;this.newBuyer='';this.phone='';this.basket=[];this.productId=null;this.warehouse='MAIN';this.quantity=1;this.amount=null;this.error.set('');this.updateAllocationLines();this.editing.set(true)}
 save(){if(!this.payMode()){this.checkout();return}if(this.busy()||!this.reference.trim()||(!this.payMode()&&this.directAllocations()===null))return;const pay=this.payMode();if(pay?(!Number.isInteger(this.saleId)||!this.amount||this.amount<=0):(!Number.isInteger(this.customerId)||!Number.isInteger(this.productId)||!Number.isInteger(this.quantity)||this.quantity<1||!this.warehouse.trim())){this.error.set('Enter valid transaction details.');return}this.busy.set(true);this.error.set('');const url=pay?'/api/sales/'+this.saleId+'/payments':'/api/sales';const body=pay?{reference:this.reference,amount:this.amount,method:'CASH'}:{reference:this.reference,customerId:this.customerId,productId:this.productId,warehouse:this.warehouse,quantity:this.quantity,allocations:this.directAllocations()?.map(({identityId,quantity})=>({identityId,quantity}))};this.write=this.http.post(url,body,{headers:this.headers()}).subscribe({next:()=>{this.busy.set(false);this.editing.set(false);this.load()},error:e=>{this.busy.set(false);this.error.set(typeof e.error?.detail==='string'?e.error.detail:e.status===409?'Transaction conflicts with existing records, available stock or outstanding balance.':'Unable to record transaction. Verify details before retrying.')}})}
}
