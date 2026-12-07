import { CurrencyPipe, DatePipe } from '@angular/common';
import { HttpClient, HttpErrorResponse, HttpHeaders } from '@angular/common/http';
import { Component, DestroyRef, Input, OnChanges, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { Subscription, finalize } from 'rxjs';
import { SupplierInvoicesComponent } from './supplier-invoices.component';
import { SupplierCashWorkspaceComponent } from './supplier-cash-workspace.component';

type Kind = 'PAYMENT' | 'REFUND';
type Request = {type: Kind; reference: string; amount: number};
type Entry = Request & {id: number; recordedAt: string; actor: string; partOfBatch: boolean};
type Snapshot = {
  orderId: number; receivedCost: number; returnedCost: number; netGoodsCost: number;
  paidAmount: number; refundedAmount: number; outstandingAmount: number;
  supplierCredit: number; entries: Entry[]; entryPage: number; entrySize: number; totalEntries: number;
};
type Order = {orderId: number; reference: string; vendor: string; status: string; vendorId: number};
type Page = {content: Order[]; last: boolean};

@Component({
  selector: 'crm-supplier-settlements',
  imports: [CurrencyPipe, DatePipe, FormsModule, MatButtonModule, SupplierInvoicesComponent, SupplierCashWorkspaceComponent],
  templateUrl: './supplier-settlements.component.html',
  styles: [`
    .balance-grid{display:grid;grid-template-columns:repeat(auto-fit,minmax(min(100%,10rem),1fr));gap:.75rem;margin:1rem}
    .balance{margin:0;border:1px solid var(--line);padding:.85rem;border-radius:.9rem}
    .balance dt{color:var(--muted);font-size:.82rem}.balance dd{margin:.35rem 0 0;font-weight:700}
    .body{padding:0 1rem 1rem}.actions{display:flex;flex-wrap:wrap;align-items:center;gap:.5rem}
    .workspace-form{display:grid;gap:.8rem}.fields{display:grid;grid-template-columns:repeat(auto-fit,minmax(min(100%,11rem),1fr));gap:.85rem}
    label{display:grid;gap:.3rem}input,select{min-width:0}
    .review{border:1px solid var(--line);border-radius:.9rem;padding:.8rem}
    .table-scroll{overflow-x:auto}dt,dd,td{overflow-wrap:anywhere}
  `],
})
export class SupplierSettlementsComponent implements OnChanges {
  @Input({required:true}) token = '';
  @Input() canRecord = false;
  @Input() showDebitMatches = true;
  @Input() allowDebitMatch = true;
  private readonly http = inject(HttpClient);
  private readonly destroy = inject(DestroyRef);
  private details?: Subscription;
  private ordersRequest?: Subscription;
  readonly orders = signal<Order[]>([]);
  readonly page = signal(0);
  readonly hasNext = signal(false);
  readonly listing = signal(false);
  readonly listError = signal('');
  readonly snapshot = signal<Snapshot|null>(null);
  readonly selectedId = signal<number|null>(null);
  readonly loading = signal(false);
  readonly saving = signal(false);
  readonly loadingHistory = signal(false);
  readonly historyError = signal('');
  readonly detailError = signal('');
  readonly formError = signal('');
  readonly notice = signal('');
  readonly pending = signal<Request|null>(null);
  readonly retryRequired = signal(false);
  orderId = '';
  type: Kind = 'PAYMENT';
  reference = '';
  amount = '';

  ngOnChanges(): void { if (this.token && !this.ordersRequest) this.loadOrders(); }
  private headers(): HttpHeaders { return new HttpHeaders({Authorization:'Bearer '+this.token}); }
  private path(id: number): string { return '/api/supplier-settlements/'+id; }

  loadOrders(): void {
    this.ordersRequest?.unsubscribe();
    this.listing.set(true);
    this.listError.set('');
    this.ordersRequest = this.http.get<Page>('/api/supplier-settlements', {
      headers:this.headers(), params:{page:this.page(),size:25}
    }).pipe(takeUntilDestroyed(this.destroy),finalize(() => this.listing.set(false))).subscribe({
      next: result => { this.orders.set(result.content); this.hasNext.set(!result.last); },
      error: () => { this.orders.set([]); this.hasNext.set(false); this.listError.set('Could not load purchase orders. Retry or enter an order ID.'); }
    });
  }
  move(delta: number): void {
    if (this.listing() || this.page()+delta<0 || (delta>0&&!this.hasNext())) return;
    this.page.update(page=>page+delta);
    this.loadOrders();
  }
  refreshOpenOrder():void { const id=this.selectedId(); if(id!==null)this.open(id); }
  findOrder(): void {
    const raw = this.orderId.trim();
    const id = Number(raw);
    if (!/^\d+$/.test(raw) || !Number.isSafeInteger(id) || id<=0) {
      this.detailError.set('Enter a valid purchase order ID.'); return;
    }
    this.open(id);
  }
  open(id: number): void {
    if (this.saving() || this.pending()) return;
    this.details?.unsubscribe();
    this.selectedId.set(id);
    this.orderId = String(id);
    this.snapshot.set(null);
    this.historyError.set('');
    this.detailError.set('');
    this.notice.set('');
    this.formError.set('');
    this.reference = '';
    this.amount = '';
    this.type = 'PAYMENT';
    this.loading.set(true);
    this.details = this.http.get<Snapshot>(this.path(id), {headers:this.headers()})
      .pipe(takeUntilDestroyed(this.destroy),finalize(() => this.loading.set(false))).subscribe({
      next: value => { this.snapshot.set(value); this.type = value.outstandingAmount>0?'PAYMENT':'REFUND'; },
      error: failure => this.detailError.set(failure.status===404 ? 'Purchase order not found.' : 'Could not load this settlement. Try again.')
    });
  }
  moveHistory(delta: number): void {
    const current = this.snapshot();
    if (!current || this.pending() || this.saving() || this.loadingHistory()) return;
    const next = current.entryPage + delta;
    if (next<0 || next*current.entrySize>=current.totalEntries) return;
    this.loadingHistory.set(true);
    this.historyError.set('');
    this.details = this.http.get<Snapshot>(this.path(current.orderId), {
      headers:this.headers(), params:{page:next,size:current.entrySize}
    }).pipe(takeUntilDestroyed(this.destroy),finalize(() => this.loadingHistory.set(false))).subscribe({
      next: value => this.snapshot.set(value),
      error: () => this.historyError.set('Could not load this page. Retry or reload the settlement.')
    });
  }
  maxAmount(snapshot: Snapshot): number {
    return this.type==='PAYMENT' ? snapshot.outstandingAmount : snapshot.supplierCredit;
  }
  review(): void {
    const current = this.snapshot();
    if (!this.canRecord || !current || this.pending() || this.saving() || this.loadingHistory()) return;
    const reference = this.reference.trim().toUpperCase();
    const raw = this.amount.trim();
    const amount = Number(raw);
    this.formError.set('');
    this.notice.set('');
    if (!/^[A-Z0-9._/-]{1,80}$/.test(reference)) {
      this.formError.set('Enter a reference of up to 80 letters, numbers, or . _ / -.'); return;
    }
    if (!/^\d+(?:\.\d{1,2})?$/.test(raw) || !Number.isSafeInteger(Math.round(amount*100)) || amount<=0 || amount>this.maxAmount(current)) {
      this.formError.set('Enter a positive amount within the available balance, with no more than two decimal places.'); return;
    }
    this.pending.set({type:this.type,reference,amount});
  }
  clearReview(): void {
    if (this.saving()) return;
    this.pending.set(null);
    this.retryRequired.set(false);
    this.formError.set('');
  }
  abandonRetry(): void {
    const id = this.selectedId();
    if (id===null || this.saving()) return;
    this.clearReview();
    this.open(id);
  }
  record(): void {
    const draft = this.pending();
    const id = this.selectedId();
    if (!draft || id===null || !this.canRecord || this.saving()) return;
    this.saving.set(true);
    this.formError.set('');
    this.http.post<Snapshot>(this.path(id),draft,{headers:this.headers()})
      .pipe(takeUntilDestroyed(this.destroy),finalize(() => this.saving.set(false))).subscribe({
        next: value => {
          this.snapshot.set(value);
          this.type = value.outstandingAmount>0?'PAYMENT':'REFUND';
          this.pending.set(null);
          this.retryRequired.set(false);
          this.reference = '';
          this.amount = '';
          this.notice.set((draft.type==='PAYMENT'?'Payment':'Refund')+' confirmed in CRM under reference '+draft.reference+'. No money was transferred.');
        },
        error: (failure: HttpErrorResponse) => {
          const uncertain = failure.status===0 || failure.status>=500 || this.retryRequired();
          this.retryRequired.set(uncertain);
          this.formError.set(uncertain
            ? 'The result could not be confirmed. Retry this exact entry with the same reference, or reload the history before recording another entry.'
            : failure.status===409
              ? 'The reference or available balance changed. Cancel the review and reload the settlement before trying again.'
              : 'The entry could not be recorded. Check your access, reference, and balance.');
        }
      });
  }
}
