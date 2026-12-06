import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { Component, DestroyRef, Input, OnChanges, SimpleChanges, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { Subscription, finalize } from 'rxjs';
import { Paged, SUPPLIER_FINANCE, SupplierInrPipe, cents, headers, problem, validReference } from './supplier-finance-form';

type InvoiceInput = {reference: string; invoiceDate: string; taxableAmount: string; taxAmount: string; withholdingAmount: string};
type Invoice = InvoiceInput & {
  id: number; invoiceTotal: string; statedNetAfterWithholding: string; recordedAt: string; actor: string;
};
const blank = (): InvoiceInput => ({reference:'',invoiceDate:'',taxableAmount:'',taxAmount:'0',withholdingAmount:'0'});

@Component({
  selector: 'crm-supplier-invoices',
  imports: [SupplierInrPipe, FormsModule, MatButtonModule],
  template: `
  <section class="panel" aria-labelledby="supplier-invoices-heading">
    <header class="panel-head"><div><h2 id="supplier-invoices-heading">Supplier invoice documents · order #{{orderId}}</h2>
    <p>Capture amounts from the supplier’s actual invoice. This record does not change the goods balance, certify GST, or remit withholding.</p></div></header>
    <div class="body">
      @if (notice()) {<p role="status">{{notice()}}</p>}
      @if (error()) {<p role="alert">{{error()}}</p>}
      @if(canRecord && !pending()) {
        <form (ngSubmit)="review()">
          <div class="fields">
            <label>Supplier invoice number <input name="invoiceNumber" maxlength="80" [(ngModel)]="draft.reference" required></label>
            <label>Invoice date <input name="invoiceDate" type="date" [(ngModel)]="draft.invoiceDate" required></label>
            <label>Value before tax (INR) <input name="taxableAmount" inputmode="decimal" [(ngModel)]="draft.taxableAmount" required></label>
            <label>Documented tax (INR) <input name="taxAmount" inputmode="decimal" [(ngModel)]="draft.taxAmount" required></label>
            <label>Documented withholding (INR) <input name="withholdingAmount" inputmode="decimal" [(ngModel)]="draft.withholdingAmount" required></label>
          </div>
          <button mat-stroked-button type="submit">Review supplier invoice</button>
        </form>
      }
      @if(pending();as item){
        <section class="review" aria-label="Review captured supplier invoice">
          <p><strong>{{item.reference}}</strong> · <time [attr.datetime]="item.invoiceDate">{{item.invoiceDate}}</time></p>
          <p>{{item.taxableAmount | supplierInr}} before tax · {{item.taxAmount | supplierInr}} tax · {{item.withholdingAmount | supplierInr}} withheld</p>
          <button mat-flat-button type="button" [disabled]="saving()" (click)="save()">Confirm invoice record</button>
          <button mat-button type="button" [disabled]="saving()||uncertain()" (click)="pending.set(null)">Edit details</button>
          @if(uncertain()){<button mat-button type="button" [disabled]="saving()" (click)="resolve()">Reload documents</button>}
        </section>
      }
      @if(loading()){<p role="status">Loading invoice documents…</p>}
      @if(invoices().length){
        <div class="table-scroll"><table>
          <thead><tr><th scope="col">Invoice</th><th scope="col">Date</th><th scope="col">Document total</th>
            <th scope="col">Tax</th><th scope="col">Withholding</th><th scope="col">Stated net</th><th scope="col">Recorded by</th></tr></thead>
          <tbody>@for(invoice of invoices();track invoice.id){
            <tr><td>{{invoice.reference}}</td><td>{{invoice.invoiceDate}}</td>
              <td>{{invoice.invoiceTotal | supplierInr}}</td><td>{{invoice.taxAmount | supplierInr}}</td>
              <td>{{invoice.withholdingAmount | supplierInr}}</td><td>{{invoice.statedNetAfterWithholding | supplierInr}}</td><td>{{invoice.actor}}</td></tr>
          }</tbody>
        </table></div>
      } @else if (!loading()) {<p>No supplier invoices recorded on this page.</p>}
      <div class="actions">
        <button mat-button type="button" (click)="load(page()-1)" [disabled]="loading()||page()===0">Previous invoices</button>
        <span>Page {{page()+1}}</span>
        <button mat-button type="button" (click)="load(page()+1)" [disabled]="loading()||!hasNext()">Next invoices</button>
      </div>
    </div>
  </section>
  `,
  styles: [`
    .body{padding:1rem}.actions{display:flex;flex-wrap:wrap;align-items:center;gap:.5rem}.table-scroll{overflow:auto}
    .fields{display:grid;grid-template-columns:repeat(auto-fit,minmax(min(100%,11rem),1fr));gap:.75rem;margin-bottom:.7rem}
    label{display:grid;gap:.25rem}input{min-width:0}.review{border:1px solid var(--line);border-radius:.7rem;padding:.75rem;margin-bottom:.75rem}
  `]
})
export class SupplierInvoicesComponent implements OnChanges {
  @Input({required:true}) token = '';
  @Input({required:true}) orderId = 0;
  @Input() canRecord = false;
  private readonly http = inject(HttpClient);
  private readonly destroy = inject(DestroyRef);
  private getting?: Subscription;
  private writing?: Subscription;
  readonly loading = signal(false);
  readonly saving = signal(false);
  readonly uncertain = signal(false);
  readonly invoices = signal<Invoice[]>([]);
  readonly pending = signal<InvoiceInput|null>(null);
  readonly error = signal('');
  readonly notice = signal('');
  readonly page = signal(0);
  readonly hasNext = signal(false);
  draft = blank();

  ngOnChanges(changes: SimpleChanges): void {
    if (changes['orderId']) {
      this.writing?.unsubscribe(); this.pending.set(null); this.uncertain.set(false); this.draft=blank();
      this.invoices.set([]); this.notice.set(''); this.load(0);
    }
  }
  private path(): string { return SUPPLIER_FINANCE + '/' + this.orderId + '/supplier-invoices'; }
  load(number: number): void {
    if (!this.token || this.orderId <= 0 || number < 0) return;
    this.getting?.unsubscribe();
    this.error.set(''); this.loading.set(true);
    this.getting=this.http.get<Paged<Invoice>>(this.path(),{headers:headers(this.token),params:{page:number,size:10}})
      .pipe(takeUntilDestroyed(this.destroy),finalize(()=>this.loading.set(false))).subscribe({
        next: r=>{this.invoices.set(r.content);this.page.set(r.number);this.hasNext.set(!r.last);},
        error: err=>this.error.set(problem(err,'Could not load supplier invoice documents.'))
      });
  }
  review(): void {
    if(!this.canRecord || this.saving() || this.pending()) return;
    const ref=this.draft.reference.trim();
    const taxable=cents(this.draft.taxableAmount), tax=cents(this.draft.taxAmount), withheld=cents(this.draft.withholdingAmount);
    this.error.set(''); this.notice.set('');
    if (!validReference(ref) || !this.draft.invoiceDate || taxable===null || taxable===0n || tax===null || withheld===null || withheld>taxable+tax){
      this.error.set('Enter the invoice number, date, and exact amounts shown on the supplier document.'); return;
    }
    this.pending.set({reference:ref,invoiceDate:this.draft.invoiceDate,taxableAmount:this.draft.taxableAmount.trim(),
      taxAmount:this.draft.taxAmount.trim(),withholdingAmount:this.draft.withholdingAmount.trim()});
  }
  resolve(): void { this.pending.set(null); this.uncertain.set(false); this.load(0); }
  save(): void {
    const input=this.pending();
    if(!this.canRecord || !input || this.saving()) return;
    this.error.set(''); this.saving.set(true);
    this.writing=this.http.post<Invoice>(this.path(),input,{headers:headers(this.token)})
      .pipe(takeUntilDestroyed(this.destroy),finalize(()=>this.saving.set(false))).subscribe({
        next: r=>{this.notice.set('Supplier invoice '+r.reference+' recorded.'); this.draft=blank(); this.resolve();},
        error: (err: HttpErrorResponse)=>{
          if(err.status===0 || err.status>=500 || this.uncertain()){
            this.uncertain.set(true); this.error.set('Result unconfirmed. Retry these exact details or reload the documents.');
          }else this.error.set(problem(err,'Could not record the supplier invoice.'));
        }
      });
  }
}
