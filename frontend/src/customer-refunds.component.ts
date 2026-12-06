import {CurrencyPipe, DatePipe} from '@angular/common';
import {HttpClient, HttpErrorResponse, HttpHeaders} from '@angular/common/http';
import {Component, DestroyRef, EventEmitter, Input, Output, inject, signal} from '@angular/core';
import {takeUntilDestroyed} from '@angular/core/rxjs-interop';
import {FormsModule} from '@angular/forms';
import {A11yModule} from '@angular/cdk/a11y';
import {MatButtonModule} from '@angular/material/button';
import {finalize} from 'rxjs';

type Refund = {id:number; reference:string; amount:number; actualDate:string; reason:string; recordedAt:string; recordedBy:string};
type RefundHistory = {paymentId:number; saleId:number; originalAmount:number; refundableAmount:number;
  content:Refund[]; page:number; totalPages:number};
type RefundInput = Readonly<{reference:string;amount:string;actualDate:string;reason:string}>;

@Component({
 selector:'crm-customer-refunds',
 imports:[CurrencyPipe,DatePipe,FormsModule,A11yModule,MatButtonModule],
 template:`
 <article class="panel">
  <div class="table-toolbar">
   <div><h2>Customer refund records</h2><small>Look up an original payment to see or record refunds already completed outside the CRM.</small></div>
  </div>
  <form class="refund-search" (ngSubmit)="lookup()">
   <label>Original payment ID <input type="number" min="1" step="1" name="paymentId" [(ngModel)]="paymentId"
       inputmode="numeric" required [disabled]="loading() || saving()"></label>
   <button mat-button type="submit" [disabled]="!validId() || loading() || saving()">{{ loading()?'Looking up…':'Find payment' }}</button>
  </form>
  @if (lookupError()) { <p class="error alert" role="alert">{{ lookupError() }}</p> }
  @if (message()) { <p class="alert" role="status">{{ message() }}</p> }
  @if (history(); as data) {
   <div class="refund-summary">
    <p>Payment #{{ data.paymentId }} · Sale #{{ data.saleId }} · Originally {{ data.originalAmount | currency:'INR' }}
       · Remaining refundable amount {{ data.refundableAmount | currency:'INR' }}</p>
    @if (canRecord && data.refundableAmount>0 && !editing()) {
      <button mat-flat-button type="button" [disabled]="loading() || saving()" (click)="open()">Record completed refund</button>
    }
   </div>
   @if (data.content.length) {
    <div class="table-scroll" tabindex="0" aria-label="Customer refund history">
     <table><thead><tr><th scope="col">Reference</th><th scope="col">Refund date (IST)</th><th scope="col">Amount</th><th scope="col">Reason</th><th scope="col">Recorded by</th></tr></thead>
      <tbody>@for (row of data.content; track row.id) {
       <tr><td>{{row.reference}}</td><td>{{row.actualDate}}</td><td>{{row.amount | currency:'INR'}}</td>
        <td class="refund-reason">{{row.reason}}</td><td>{{row.recordedBy}} · {{row.recordedAt | date:'medium'}}</td></tr>
      }</tbody>
     </table>
    </div>
    @if (data.totalPages>1) {
      <div class="pager">
       <button mat-button type="button" [disabled]="loading() || data.page===0" (click)="load(data.paymentId,data.page-1)">Newer</button>
       <span>Page {{data.page+1}} of {{data.totalPages}}</span>
       <button mat-button type="button" [disabled]="loading() || data.page+1>=data.totalPages" (click)="load(data.paymentId,data.page+1)">Older</button>
      </div>
    }
   } @else { <p class="empty">No refund records yet.</p> }
  }
 </article>
 @if (editing() && history(); as data) {
  <div class="modal-backdrop">
   <section class="panel modal" role="dialog" aria-modal="true" aria-labelledby="refund-title"
     cdkTrapFocus [cdkTrapFocusAutoCapture]="true" (keydown.escape)="close()">
     <h2 id="refund-title">Record a completed customer refund</h2>
     <p>This action does not send money or issue a credit note. It reduces the recorded paid amount and may reopen the outstanding balance.</p>
     <p>Original payment #{{ data.paymentId }} · Sale #{{ data.saleId }}</p>
     @if (issued(); as entry) {
       <p><strong>INR {{ entry.amount }}</strong> on {{ entry.actualDate }} (IST) · {{ entry.reference }}</p>
       <p class="refund-reason">{{ entry.reason }}</p>
       <div class="form-actions">
        <button mat-button type="button" [disabled]="saving()" (click)="issued.set(null)">Edit</button>
        <button mat-flat-button type="button" [disabled]="saving()" (click)="record()">{{ saving()?'Recording…':'Confirm refund record' }}</button>
       </div>
     } @else {
       <form (ngSubmit)="review()" #form="ngForm">
        <div class="fields">
         <label>External transfer or cash receipt reference <input cdkFocusInitial name="reference" maxlength="80" required [(ngModel)]="reference"></label>
         <label>Amount (INR) <input name="amount" inputmode="decimal" maxlength="20" required [(ngModel)]="amount"></label>
         <label>Date refund was completed <input type="date" name="actualDate" required [(ngModel)]="actualDate"></label>
         <label>Refund reason <textarea name="reason" maxlength="500" required [(ngModel)]="reason"></textarea></label>
        </div>
        <div class="form-actions">
         <button mat-button type="button" (click)="close()">Cancel</button>
         <button mat-flat-button type="submit" [disabled]="form.invalid">Review refund record</button>
        </div>
       </form>
     }
     @if (error()) { <p class="error alert" role="alert">{{ error() }}</p> }
   </section>
  </div>
 }
 `,
 styles:[`
 .refund-search,.refund-summary { display:flex; flex-wrap:wrap; gap:.8rem; align-items:end; padding:.8rem 1rem; }
 .refund-summary { align-items:center; justify-content:space-between; }
 .refund-summary p { margin:0; }
 .refund-reason { white-space:pre-wrap; overflow-wrap:anywhere; }
 textarea { display:block; inline-size:100%; min-block-size:4.5rem; resize:vertical; }
 `]
})
export class CustomerRefundsComponent {
 @Input({required:true}) token='';
 @Input() canRecord=false;
 @Output() changed=new EventEmitter<void>();
 private readonly http=inject(HttpClient);
 private readonly destroy=inject(DestroyRef);
 readonly loading=signal(false);
 readonly saving=signal(false);
 readonly lookupError=signal('');
 readonly error=signal('');
 readonly message=signal('');
 readonly history=signal<RefundHistory|null>(null);
 readonly editing=signal(false);
 readonly issued=signal<RefundInput|null>(null);
 paymentId:number|null=null;
 reference=''; amount=''; actualDate=''; reason='';

 validId():boolean { return this.paymentId!==null&&Number.isSafeInteger(this.paymentId)&&this.paymentId>0; }
 lookup():void {
   if(!this.validId()||this.paymentId===null||this.loading()||this.editing())return;
   this.message.set('');this.history.set(null);this.load(this.paymentId,0);
 }
 load(id:number,page:number):void {
   if(this.loading()||page<0)return;
   this.loading.set(true);this.lookupError.set('');
   this.http.get<RefundHistory>('/api/payments/'+id+'/refunds',{headers:this.headers(),params:{page,size:25}})
     .pipe(takeUntilDestroyed(this.destroy),finalize(()=>this.loading.set(false))).subscribe({
       next:r=>this.history.set(r),error:e=>this.lookupError.set(this.explain(e,'Unable to read the refund history.'))
     });
 }
 open():void {
   if(!this.canRecord||this.loading()||this.saving())return;
   this.reference='';this.amount='';this.actualDate='';this.reason='';this.error.set('');this.issued.set(null);this.editing.set(true);
 }
 close():void { if(!this.saving())this.editing.set(false); }
 review():void {
   const reference=this.reference.trim(),amount=this.amount.trim(),reason=this.reason.trim();
   if(!this.canRecord||!this.editing()||this.saving())return;
   if(!/^[a-z0-9][a-z0-9._:/-]{0,79}$/i.test(reference)||!/^\d{1,17}(\.\d{1,2})?$/.test(amount)
       ||!/[1-9]/.test(amount)||!this.actualDate||!reason){
       this.error.set('Enter a valid transfer reference, positive INR amount, completion date, and reason.');return;
   }
   this.error.set('');this.issued.set({reference,amount,actualDate:this.actualDate,reason});
 }
 record():void {
   const data=this.history(),input=this.issued();
   if(!this.canRecord||!data||!input||!this.editing()||this.saving())return;
   this.saving.set(true);this.error.set('');
   this.http.post<Refund>('/api/payments/'+data.paymentId+'/refunds',input,{headers:this.headers()})
     .pipe(takeUntilDestroyed(this.destroy),finalize(()=>this.saving.set(false))).subscribe({
       next:r=>{this.editing.set(false);this.message.set('Refund '+r.reference+' recorded. No money was sent.');this.load(data.paymentId,0);this.changed.emit();},
       error:e=>this.error.set(this.explain(e,'Unable to record the refund. Keep the same transfer reference for an exact retry.'))
     });
 }
 private headers():HttpHeaders {return new HttpHeaders({Authorization:'Bearer '+this.token});}
 private explain(e:HttpErrorResponse,fallback:string):string { return typeof e.error?.detail==='string'?e.error.detail:fallback; }
}
