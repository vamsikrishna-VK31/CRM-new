import { DatePipe } from '@angular/common';
import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { Component, DestroyRef, EventEmitter, Input, Output, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { Subscription, finalize } from 'rxjs';
import { Paged, SUPPLIER_FINANCE, SupplierInrPipe, cents, headers, problem, validReference } from './supplier-finance-form';

type Allocation = {orderId: number; amount: string};
type BatchInput = {reference: string; amount: string; allocations: Allocation[]};
type Batch = BatchInput & {recordedAt: string; actor: string; vendorId: number};
type DebitInput = {settlementReference: string; accountAlias: string; bankReference: string; debitDate: string; amount: string};
type Debit = DebitInput & {recordedAt: string; actor: string};
type Review = {type:'batch'; value:BatchInput} | {type:'debit'; value:DebitInput};
const debitDraft = (): DebitInput => ({settlementReference:'',accountAlias:'',bankReference:'',debitDate:'',amount:''});

@Component({
  selector:'crm-supplier-cash-workspace',
  imports:[SupplierInrPipe, DatePipe, FormsModule, MatButtonModule],
  template:`
    <section class="panel" aria-labelledby="batch-title">
      <header class="panel-head"><div><h2 id="batch-title">Multi-order supplier payments</h2>
        <p>Allocate an existing external payment across purchase orders for the same supplier. CRM does not send funds.</p></div></header>
      <div class="body">
        @if(canRecord && !pending()){
          <form (ngSubmit)="reviewBatch()">
            <div class="fields">
              <label>External payment reference <input name="batchReference" maxlength="80" [(ngModel)]="batchReference" required></label>
              <label>Total payment already sent (INR) <input name="batchAmount" inputmode="decimal" [(ngModel)]="batchAmount" required></label>
            </div>
            <fieldset><legend>Allocate to purchase orders</legend>
              @for(line of allocations;track line;let index=$index){
                <div class="fields">
                  <label>Purchase order ID {{index+1}} <input [name]="'batchOrder'+index" inputmode="numeric" [(ngModel)]="line.id" required></label>
                  <label>Allocated amount {{index+1}} (INR) <input [name]="'batchLineAmount'+index" inputmode="decimal" [(ngModel)]="line.amount" required></label>
                  @if(allocations.length>2){<button mat-button type="button" (click)="removeAllocation(index)" [attr.aria-label]="'Remove allocation '+(index+1)">Remove</button>}
                </div>
              }
              <button mat-button type="button" (click)="addAllocation()" [disabled]="allocations.length>=25">Add purchase order</button>
            </fieldset>
            <button mat-stroked-button type="submit">Review payment allocation</button>
          </form>
        }
        @if(pending();as draft){
          @if(draft.type==='batch'){
            <section class="review" aria-label="Review supplier payment allocations">
              <p><strong>{{draft.value.reference}}</strong> · {{draft.value.amount | supplierInr}} already sent</p>
              <ul>@for(line of draft.value.allocations;track line.orderId){
                <li>Order #{{line.orderId}}: {{line.amount | supplierInr}}</li>
              }</ul>
              <p>This records allocations only. Confirm against the original payment evidence.</p>
              <button mat-flat-button type="button" (click)="saveBatch(draft.value)" [disabled]="saving()">{{uncertain()?'Retry exact allocation':'Confirm payment allocation'}}</button>
              <button mat-button type="button" (click)="clearPending()" [disabled]="saving()||uncertain()">Edit allocations</button>
              @if(uncertain()){<button mat-button type="button" (click)="checkBatch(draft.value.reference)" [disabled]="saving()||batchLoading()">Check recorded batch</button>}
            </section>
          }
        }
        @if(batchError()){<p role="alert">{{batchError()}}</p>}
        <form class="fields lookup" (ngSubmit)="lookupBatch()">
          <label>Find recorded payment batch <input name="lookupBatchReference" maxlength="80" [(ngModel)]="lookupReference" required></label>
          <button mat-button type="submit" [disabled]="batchLoading()||saving()">Look up batch</button>
        </form>
        @if(batch();as result){
          <section aria-label="Recorded supplier payment batch">
            <p role="status"><strong>{{result.reference}}</strong> · {{result.amount | supplierInr}} · {{result.actor}} · {{result.recordedAt | date:'medium'}}</p>
            <ul>@for(line of result.allocations;track line.orderId){<li>Order #{{line.orderId}}: {{line.amount | supplierInr}}</li>}</ul>
          </section>
        }
      </div>
    </section>
    @if(showDebitMatches){<section class="panel" aria-labelledby="debit-title">
      <header class="panel-head"><div><h2 id="debit-title">Supplier debit reconciliation</h2>
        <p>Manually link a verified statement debit to one recorded payment or batch. This does not contact a bank or change balances.</p></div>
        <button mat-button type="button" (click)="loadDebits(0)" [disabled]="debitLoading()">Load debit matches</button>
      </header>
      <div class="body">
        @if(canRecord && allowDebitMatch && !pending()){
          <form (ngSubmit)="reviewDebit()">
            <div class="fields">
              <label>Recorded settlement reference <input name="settlementReference" maxlength="80" [(ngModel)]="debit.settlementReference" required></label>
              <label>Statement account alias (not an account number) <input name="accountAlias" maxlength="40" [(ngModel)]="debit.accountAlias" required></label>
              <label>Bank statement debit reference <input name="bankReference" maxlength="80" [(ngModel)]="debit.bankReference" required></label>
              <label>Debit date <input name="debitDate" type="date" [(ngModel)]="debit.debitDate" required></label>
              <label>Exact debit amount (INR) <input name="debitAmount" inputmode="decimal" [(ngModel)]="debit.amount" required></label>
            </div>
            <button mat-stroked-button type="submit">Review debit match</button>
          </form>
        }
        @if(pending();as draft){
          @if(draft.type==='debit'&&allowDebitMatch){
            <section class="review" aria-label="Review verified supplier debit">
              <p>{{draft.value.accountAlias}} · {{draft.value.bankReference}} · {{draft.value.debitDate}}</p>
              <p>{{draft.value.amount | supplierInr}} matches settlement <strong>{{draft.value.settlementReference}}</strong>.</p>
              <button mat-flat-button type="button" (click)="saveDebit(draft.value)" [disabled]="saving()">{{uncertain()?'Retry exact debit match':'Confirm debit match'}}</button>
              <button mat-button type="button" (click)="clearPending()" [disabled]="saving()||uncertain()">Edit debit details</button>
              @if(uncertain()){<button mat-button type="button" (click)="loadDebits(0)" [disabled]="debitLoading()">Check debit history</button>}
            </section>
          }
        }
        @if(debitError()){<p role="alert">{{debitError()}}</p>}
        @if(debitNotice()){<p role="status">{{debitNotice()}}</p>}
        @if(debitLoading()){<p role="status">Loading supplier debit matches…</p>}
        @if(debitMatches();as matches){
          @if(matches.content.length){
            <div class="table-scroll"><table>
              <thead><tr><th scope="col">Settlement</th><th scope="col">Account alias</th><th scope="col">Bank reference</th>
                <th scope="col">Date</th><th scope="col">Amount</th><th scope="col">Recorded by</th></tr></thead>
              <tbody>@for(match of matches.content;track match.settlementReference){
                <tr><td>{{match.settlementReference}}</td><td>{{match.accountAlias}}</td><td>{{match.bankReference}}</td>
                  <td>{{match.debitDate}}</td><td>{{match.amount | supplierInr}}</td><td>{{match.actor}}</td></tr>
              }</tbody>
            </table></div>
          } @else {<p>No debit matches on this page.</p>}
          <div class="actions">
            <button mat-button type="button" [disabled]="debitLoading()||matches.number===0" (click)="loadDebits(matches.number-1)">Previous debit matches</button>
            <span>Page {{matches.number+1}}</span>
            <button mat-button type="button" [disabled]="debitLoading()||matches.last" (click)="loadDebits(matches.number+1)">Next debit matches</button>
          </div>
        }
      </div>
    </section>}
  `,
  styles:[`
    .body{padding:1rem}.fields{display:grid;grid-template-columns:repeat(auto-fit,minmax(min(100%,12rem),1fr));gap:.75rem;margin-bottom:.75rem;align-items:end}
    label{display:grid;gap:.3rem} input{min-width:0} table{min-width:36rem}.table-scroll{overflow:auto}
    fieldset,.review{border:1px solid var(--line);border-radius:.7rem;padding:.75rem;margin-bottom:.75rem}
    fieldset legend{font-weight:600}.actions{display:flex;flex-wrap:wrap;gap:.5rem;align-items:center}.lookup{margin-top:1rem}
    p[role=alert]{overflow-wrap:anywhere}ul{padding-inline-start:1.25rem}
  `]
})
export class SupplierCashWorkspaceComponent {
  @Input({required:true}) token='';
  @Input() canRecord=false;
  @Input() showDebitMatches=true;
  @Input() allowDebitMatch=true;
  @Output() batchRecorded=new EventEmitter<void>();
  private readonly http=inject(HttpClient);
  private readonly destroy=inject(DestroyRef);
  private lookup?: Subscription;
  private loadingDebits?: Subscription;
  readonly pending=signal<Review|null>(null);
  readonly saving=signal(false);
  readonly uncertain=signal(false);
  readonly batch=signal<Batch|null>(null);
  readonly batchLoading=signal(false);
  readonly batchError=signal('');
  readonly debitLoading=signal(false);
  readonly debitError=signal('');
  readonly debitNotice=signal('');
  readonly debitMatches=signal<Paged<Debit>|null>(null);
  batchReference='';
  batchAmount='';
  allocations=[{id:'',amount:''},{id:'',amount:''}];
  lookupReference='';
  debit=debitDraft();

  addAllocation():void { if(this.allocations.length<25)this.allocations.push({id:'',amount:''}); }
  removeAllocation(index:number):void { if(this.allocations.length>2)this.allocations.splice(index,1); }
  clearPending():void {
    this.pending.set(null);this.uncertain.set(false);this.batchError.set('');this.debitError.set('');
  }
  reviewBatch():void {
    if(!this.canRecord||this.saving()||this.pending())return;
    this.batchError.set('');
    const ref=this.batchReference.trim(), amount=cents(this.batchAmount);
    if(!validReference(ref)||amount===null||amount===0n){
      this.batchError.set('Enter the external payment reference and a positive total amount.');return;
    }
    const map=new Map<number,Allocation>();
    let total=0n;
    for(const line of this.allocations){
      const id=Number(line.id.trim()), value=cents(line.amount);
      if(!/^\d+$/.test(line.id.trim())||!Number.isSafeInteger(id)||id<=0||map.has(id)||value===null||value===0n){
        this.batchError.set('Use distinct purchase order IDs and positive allocation amounts.');return;
      }
      total+=value;map.set(id,{orderId:id,amount:line.amount.trim()});
    }
    if(total!==amount){this.batchError.set('The allocations must exactly equal the payment total.');return;}
    this.pending.set({type:'batch',value:{reference:ref,amount:this.batchAmount.trim(),allocations:[...map.values()]}});
  }
  saveBatch(body:BatchInput):void {
    if(!this.canRecord||this.saving())return;
    this.saving.set(true);this.batchError.set('');
    this.http.post<Batch>(SUPPLIER_FINANCE+'/batches',body,{headers:headers(this.token)})
      .pipe(takeUntilDestroyed(this.destroy),finalize(()=>this.saving.set(false))).subscribe({
        next: batch=>{this.clearPending();this.batchReference='';this.batchAmount='';
          this.allocations=[{id:'',amount:''},{id:'',amount:''}];this.showBatch(batch);},
        error: err=>this.writeError(err,this.batchError,'Could not record the payment allocation.')
      });
  }
  private showBatch(batch:Batch):void {this.batch.set(batch);this.batchRecorded.emit();}
  lookupBatch():void {this.findBatch(this.lookupReference.trim(),false);}
  checkBatch(reference:string):void {this.findBatch(reference,true);}
  private findBatch(reference:string,verify:boolean):void {
    this.batchError.set('');
    if(!validReference(reference)){this.batchError.set('Enter the recorded payment batch reference.');return;}
    this.lookup?.unsubscribe();this.batch.set(null);this.batchLoading.set(true);
    this.lookup=this.http.get<Batch>(SUPPLIER_FINANCE+'/batches',{headers:headers(this.token),params:{reference}})
      .pipe(takeUntilDestroyed(this.destroy),finalize(()=>this.batchLoading.set(false))).subscribe({
        next: r=>{
          if(verify){
            const pending=this.pending();
            if(pending?.type==='batch' && !this.sameBatch(r,pending.value)){
              this.uncertain.set(false);
              this.batchError.set('That reference is already recorded for a different allocation. Review the saved batch before editing.');
            }else this.clearPending();
          }
          this.showBatch(r);
        },
        error: err=>{
          this.batchError.set(problem(err,'Could not load the payment batch.'));
          if(verify&&err.status===404) this.uncertain.set(false);
        }
      });
  }
  reviewDebit():void {
    if(!this.canRecord||!this.showDebitMatches||!this.allowDebitMatch||this.saving()||this.pending())return;
    this.debitError.set(''); this.debitNotice.set('');
    const ref=this.debit.settlementReference.trim(), alias=this.debit.accountAlias.trim(), bankRef=this.debit.bankReference.trim();
    const amount=cents(this.debit.amount);
    if(!validReference(ref)||!validReference(alias,40)||!/^[A-Za-z]/.test(alias)||!validReference(bankRef)||!this.debit.debitDate||amount===null||amount===0n){
      this.debitError.set('Enter valid references, a date, and the verified debit amount.');return;
    }
    this.pending.set({type:'debit',value:{settlementReference:ref,accountAlias:alias,bankReference:bankRef,
      debitDate:this.debit.debitDate,amount:this.debit.amount.trim()}});
  }
  saveDebit(body:DebitInput):void {
    if(!this.canRecord||!this.showDebitMatches||!this.allowDebitMatch||this.saving())return;
    this.saving.set(true);this.debitError.set('');
    this.http.post<Debit>(SUPPLIER_FINANCE+'/debit-matches',body,{headers:headers(this.token)})
      .pipe(takeUntilDestroyed(this.destroy),finalize(()=>this.saving.set(false))).subscribe({
        next: r=>{this.clearPending();this.debit=debitDraft();this.debitNotice.set('Debit '+r.bankReference+' matched to '+r.settlementReference+'.');this.loadDebits(0);},
        error: err=>this.writeError(err,this.debitError,'Could not record the debit match.')
      });
  }
  loadDebits(page:number):void {
    if(!this.showDebitMatches)return;
    this.loadingDebits?.unsubscribe();this.debitLoading.set(true);
    this.loadingDebits=this.http.get<Paged<Debit>>(SUPPLIER_FINANCE+'/debit-matches',
      {headers:headers(this.token),params:{page,size:10}})
      .pipe(takeUntilDestroyed(this.destroy),finalize(()=>this.debitLoading.set(false))).subscribe({
        next: r=>{
          this.debitMatches.set(r);
          const pending=this.pending();
          if(this.uncertain()&&pending?.type==='debit'&&r.content.some(m=>this.sameDebit(m,pending.value)))this.clearPending();
        },
        error: err=>this.debitError.set(problem(err,'Could not load supplier debit matches.'))
      });
  }
  private sameBatch(saved:Batch,draft:BatchInput):boolean {
    return saved.allocations.length===draft.allocations.length && draft.allocations.every(allocation=>
      saved.allocations.some(line=>line.orderId===allocation.orderId && cents(String(line.amount))===cents(allocation.amount)));
  }
  private sameDebit(saved:Debit,draft:DebitInput):boolean {
    return saved.settlementReference===draft.settlementReference.toUpperCase() && saved.accountAlias===draft.accountAlias.toUpperCase()
      && saved.bankReference===draft.bankReference.toUpperCase() && saved.debitDate===draft.debitDate
      && cents(String(saved.amount))===cents(draft.amount);
  }
  private writeError(err:HttpErrorResponse,target:{set(message:string):void},fallback:string):void {
    if(err.status===0||err.status>=500||this.uncertain()){
      this.uncertain.set(true);
      target.set('Result unconfirmed. Retry the exact record or check whether it already appears in the history.');
    }else target.set(problem(err,fallback));
  }
}
