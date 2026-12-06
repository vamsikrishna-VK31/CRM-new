import { CurrencyPipe, DatePipe } from '@angular/common';
import { HttpClient, HttpErrorResponse, HttpHeaders } from '@angular/common/http';
import { A11yModule } from '@angular/cdk/a11y';
import { Component, DestroyRef, Input, OnChanges, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { Subscription, finalize } from 'rxjs';
import {DeliveryAllocation, OrderDeliveryAllocationsComponent} from './order-delivery-allocations.component';

type State = 'QUOTATION' | 'APPROVED' | 'ORDERED' | 'DELIVERED' | 'CANCELLED';
type Action = 'approve' | 'order' | 'deliver' | 'cancel';
type Page<T> = { content: T[]; totalPages: number; totalElements: number };
type Header = { id: number; version: number; revisionNumber: number; reference: string; customerId: number; warehouse: string; state: State; subtotal: number; tax: number; total: number; createdAt: string; updatedAt: string };
type Line = { id: number; lineNumber: number; productId: number; sku: string; productName: string; quantity: number; unitPrice: number; taxRate: number; discount: number; subtotal: number; tax: number; total: number; postedSaleId: number | null; trackingMode?:'NONE'|'LOT'|'SERIAL'; allocations?:{identityId:number;code:string;quantity:number;ledgerId:number}[]|null };
type Detail = { order: Header; lines: Line[] };
type DraftLine = { productId: number | null; quantity: number; discount: number | null };
type Revision = { id: number; revisionNumber: number; orderVersion: number; recordedAt: string; recordedBy: string; snapshot: Detail };
type Customer = { id: number; name: string; company: string | null };
type Product = { id: number; name: string; sku: string; active: boolean };
const PAGE_SIZE = 25;

@Component({
  selector: 'crm-order-pipeline',
  imports: [FormsModule, CurrencyPipe, DatePipe, MatButtonModule, A11yModule, OrderDeliveryAllocationsComponent],
  templateUrl: './order-pipeline.component.html',
  styleUrl: './order-pipeline.component.css'
})
export class OrderPipelineComponent implements OnChanges {
  @Input({ required: true }) token = '';
  @Input() canManage = true;
  @Input() canApprove = true;
  private readonly http = inject(HttpClient);
  private readonly destroy = inject(DestroyRef);
  private listRequest?: Subscription;
  private detailRequest?: Subscription;
  private historyRequest?: Subscription;

  readonly headers = signal<Header[]>([]);
  readonly customers = signal<Customer[]>([]);
  readonly products = signal<Product[]>([]);
  readonly detail = signal<Detail | null>(null);
  readonly page = signal(0);
  readonly totalPages = signal(0);
  readonly total = signal(0);
  readonly loading = signal(false);
  readonly busy = signal(false);
  readonly editing = signal(false);
  readonly editingExisting = signal(false);
  readonly history = signal<Revision[] | null>(null);
  readonly historyPage = signal(0);
  readonly historyPages = signal(0);
  readonly historyError = signal('');
  readonly historyLoading = signal(false);
  readonly selectedRevision = signal<Revision | null>(null);
  readonly pendingAction = signal<Action | null>(null);
  readonly deliveryAllocations = signal<DeliveryAllocation[] | null>(null);
  readonly listError = signal('');
  readonly detailError = signal('');
  readonly notices = signal('');
  customerId: number | null = null;
  warehouse = '';
  draft: DraftLine[] = [{ productId: null, quantity: 1, discount: null }];

  readonly stateLabels: Record<State, string> = {
    QUOTATION: 'Quotation', APPROVED: 'Approved', ORDERED: 'Ordered', DELIVERED: 'Delivered', CANCELLED: 'Cancelled'
  };
  readonly actionLabels: Record<Action, string> = {
    approve: 'Approve quote', order: 'Place order', deliver: 'Deliver and post sales', cancel: 'Cancel order'
  };

  ngOnChanges(): void {
    if (!this.token) return;
    this.page.set(0);
    this.load();
  }

  load(): void {
    this.listRequest?.unsubscribe();
    this.loading.set(true);
    this.listError.set('');
    this.listRequest = this.http.get<Page<Header>>('/api/orders', {
      headers: this.auth(), params: { page: this.page(), size: PAGE_SIZE }
    }).pipe(takeUntilDestroyed(this.destroy), finalize(() => this.loading.set(false))).subscribe({
      next: result => {
        this.headers.set(result.content); this.total.set(result.totalElements); this.totalPages.set(result.totalPages);
      },
      error: e => this.listError.set(this.explain(e, 'Unable to load quotations and orders.'))
    });
  }

  move(by: number): void {
    const next = this.page() + by;
    if (!this.loading() && next >= 0 && next < this.totalPages()) { this.page.set(next); this.load(); }
  }

  inspect(id: number): void {
    this.detailRequest?.unsubscribe();
    this.detailError.set('');
    this.pendingAction.set(null);
    this.clearHistory();
    this.detailRequest = this.http.get<Detail>('/api/orders/' + id, { headers: this.auth() })
      .pipe(takeUntilDestroyed(this.destroy)).subscribe({
        next: response => this.detail.set(response),
        error: e => this.listError.set(this.explain(e, 'Unable to load this order.'))
      });
  }

  create(): void {
    if (!this.canManage || this.busy()) return;
    this.detailError.set(''); this.notices.set(''); this.customerId = null; this.warehouse = '';
    this.draft = [{ productId: null, quantity: 1, discount: null }]; this.editingExisting.set(false); this.editing.set(true);
    this.loadQuoteOptions();
  }

  edit(): void {
    const selected = this.detail();
    if (!this.canManage || this.busy() || !selected || selected.order.state !== 'QUOTATION') return;
    this.detailError.set(''); this.pendingAction.set(null);
    this.customerId = selected.order.customerId;
    this.warehouse = selected.order.warehouse;
    this.draft = selected.lines.map(line => ({productId: line.productId, quantity: line.quantity, discount: line.discount}));
    this.editingExisting.set(true); this.editing.set(true);
    this.loadQuoteOptions();
  }

  private loadQuoteOptions(): void {
    this.http.get<Page<Customer>>('/api/customers', { headers: this.auth(), params: { size: 100 } })
      .pipe(takeUntilDestroyed(this.destroy)).subscribe({ next: result => this.customers.set(result.content), error: () => this.customers.set([]) });
    this.http.get<Page<Product>>('/api/products', { headers: this.auth(), params: { size: 100 } })
      .pipe(takeUntilDestroyed(this.destroy)).subscribe({ next: result => this.products.set(result.content.filter(p => p.active)), error: () => this.products.set([]) });
  }

  addLine(): void { if (this.draft.length < 30) this.draft = [...this.draft, { productId: null, quantity: 1, discount: null }]; }
  removeLine(index: number): void { if (this.draft.length > 1) this.draft = this.draft.filter((_, i) => i !== index); }
  close(): void {
    if (this.busy()) return;
    this.editing.set(false); this.editingExisting.set(false); this.detail.set(null); this.pendingAction.set(null); this.detailError.set('');
    this.clearHistory();
  }

  closeQuote(): void {
    if (this.busy()) return;
    this.editing.set(false); this.editingExisting.set(false); this.detailError.set('');
  }

  loadHistory(page = 0): void {
    const order = this.detail()?.order;
    if (!order || page < 0) return;
    this.historyRequest?.unsubscribe();
    this.historyError.set(''); this.historyLoading.set(true); this.selectedRevision.set(null);
    this.historyRequest = this.http.get<Page<Revision>>('/api/orders/' + order.id + '/revisions', {
      headers: this.auth(), params: { page, size: 10 }
    }).pipe(takeUntilDestroyed(this.destroy), finalize(() => this.historyLoading.set(false))).subscribe({
      next: result => {
        this.history.set(result.content); this.historyPage.set(page); this.historyPages.set(result.totalPages);
      },
      error: error => this.historyError.set(this.explain(error, 'Unable to load saved quote revisions.'))
    });
  }

  private clearHistory(): void {
    this.historyRequest?.unsubscribe();
    this.history.set(null); this.historyError.set(''); this.historyPage.set(0); this.historyPages.set(0); this.selectedRevision.set(null);
  }

  quote(): void {
    if (!this.canManage || this.busy()) return;
    this.detailError.set('');
    if (!this.goodId(this.customerId) || !this.warehouse.trim() || this.draft.some(l => !this.goodId(l.productId)
        || !Number.isSafeInteger(l.quantity) || l.quantity < 1 || l.quantity > 1_000_000_000)) {
      this.detailError.set('Enter a customer ID, warehouse, and valid product IDs and quantities.'); return;
    }
    if (new Set(this.draft.map(l => l.productId)).size !== this.draft.length) {
      this.detailError.set('Combine repeated products into one line.'); return;
    }
    if (this.draft.some(l => l.discount !== null && !/^\d+(\.\d{1,2})?$/.test(String(l.discount)))) {
      this.detailError.set('Discounts must be non-negative amounts with no more than two decimal places.'); return;
    }
    const header = this.editingExisting() ? this.detail()?.order : undefined;
    const body = {
      customerId: this.customerId, warehouse: this.warehouse, lines: this.draft,
      ...(header ? { version: header.version } : {})
    };
    this.send(header ? '/api/orders/' + header.id + '/quotation' : '/api/orders', body,
      result => {
        this.editing.set(false); this.editingExisting.set(false); this.detail.set(result); this.page.set(0); this.load();
        if (this.history() !== null) this.loadHistory();
      }, header ? 'PUT' : 'POST');
  }

  advance(state: State): Action | null {
    if (state === 'QUOTATION' && !this.canApprove) return null;
    return ({ QUOTATION: 'approve', APPROVED: 'order', ORDERED: 'deliver', DELIVERED: null, CANCELLED: null } satisfies Record<State, Action | null>)[state];
  }

  ask(action: Action): void {
    if (!this.canManage || this.busy()) return;
    this.detailError.set('');
    this.deliveryAllocations.set(null);
    this.pendingAction.set(action);
  }

  proceed(): void {
    const action = this.pendingAction(), header = this.detail()?.order;
    if (!this.canManage || !action || !header || this.busy() || (action === 'approve' && !this.canApprove)) return;
    const allocations = this.deliveryAllocations();
    if (action === 'deliver' && allocations === null) return;
    const body = action === 'approve' ? {version:header.version} : action === 'deliver' ? {allocations} : {};
    this.send('/api/orders/' + header.id + '/' + action, body, result => {
      this.detail.set(result); this.pendingAction.set(null); this.load();
    });
  }

  private goodId(value: number | null): boolean { return value !== null && Number.isSafeInteger(value) && value > 0; }
  private auth(): HttpHeaders { return new HttpHeaders({ Authorization: 'Bearer ' + this.token }); }
  private explain(e: HttpErrorResponse, message: string): string { return typeof e.error?.detail === 'string' ? e.error.detail : message; }
  private send(url: string, body: unknown, done: (result: Detail) => void, method: 'POST' | 'PUT' = 'POST'): void {
    this.busy.set(true); this.detailError.set('');
    this.http.request<Detail>(method, url, { body, headers: this.auth() })
      .pipe(takeUntilDestroyed(this.destroy), finalize(() => this.busy.set(false))).subscribe({
        next: result => { this.notices.set(result.order.reference + ' · ' + this.stateLabels[result.order.state]); done(result); },
        error: error => this.detailError.set(this.explain(error, 'Unable to save. Check the current order before retrying.'))
      });
  }
}
