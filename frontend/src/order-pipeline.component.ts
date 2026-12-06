import { CurrencyPipe, DatePipe } from '@angular/common';
import { HttpClient, HttpErrorResponse, HttpHeaders } from '@angular/common/http';
import { A11yModule } from '@angular/cdk/a11y';
import { Component, DestroyRef, Input, OnChanges, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { Subscription, finalize } from 'rxjs';
import {DeliveryAllocation, OrderDeliveryAllocationsComponent} from './order-delivery-allocations.component';

type State = 'QUOTATION' | 'APPROVED' | 'ORDERED' | 'PARTIAL' | 'DELIVERED' | 'SHORT_CLOSED' | 'CANCELLED';
type Action = 'approve' | 'order' | 'deliver' | 'ship' | 'cancel' | 'close-remainder';
type Page<T> = { content: T[]; totalPages: number; totalElements: number };
type Header = { id: number; version: number; revisionNumber: number; reference: string; customerId: number; warehouse: string; state: State; subtotal: number; tax: number; total: number; createdAt: string; updatedAt: string };
type Line = { id: number; lineNumber: number; productId: number; sku: string; productName: string; quantity: number; unitPrice: number; taxRate: number; discount: number; subtotal: number; tax: number; total: number; postedSaleId: number | null; trackingMode?:'NONE'|'LOT'|'SERIAL'; allocations?:{identityId:number;code:string;quantity:number;ledgerId:number}[]|null };
type Detail = { order: Header; lines: Line[] };
type Shipment = { id: number; reference: string; recordedAt: string; lines: { orderLineId: number; saleId: number;
  quantity: number; discount: number; subtotal: number; tax: number; total: number }[] };
type ShipmentProgress = { lineId: number; shipped: number; remaining: number; cancelled: number };
type ClosedRemainder = { reviewedVersion: number; reason: string; closedAt: string; closedBy: string;
  lines: { orderLineId: number; quantity: number; total: number; tax: number; discount: number }[] };
type ShipmentHistory = { closure: ClosedRemainder | null; progress: ShipmentProgress[]; content: Shipment[]; page: number; totalPages: number };
type ApprovalStage = 'SINGLE' | 'INITIAL' | 'FINAL';
type InitialReview = { revisionNumber: number; reviewedTotal: number; policyVersion: number;
  reviewedAt: string; reviewedBy: string; reviewerRole: string; };
type ApprovalReview = { policyVersion: number; permitted: boolean; reason: string | null;
  nextStage: ApprovalStage | null; initialReview: InitialReview | null; evidence: {
  revisionNumber: number; approvedTotal: number; policyVersion: number; approvedAt: string; approvedBy: string;
  approverRole: string; initialReview: InitialReview | null;
} | null };
type ApprovalPolicy = { version: number; escalationThreshold: string | null; separateDuties: boolean; multiStage: boolean;
  changedAt: string | null; changedBy: string | null };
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
  @Input() canClose = true;
  @Input() canShip = true;
  @Input() canConfigureApproval = false;
  private readonly http = inject(HttpClient);
  private readonly destroy = inject(DestroyRef);
  private listRequest?: Subscription;
  private detailRequest?: Subscription;
  private historyRequest?: Subscription;
  private shipmentRequest?: Subscription;
  private approvalRequest?: Subscription;
  private policyRequest?: Subscription;

  readonly approvalReview = signal<ApprovalReview | null>(null);
  readonly approvalLoading = signal(false);
  readonly approvalError = signal('');
  readonly approvalPolicy = signal<ApprovalPolicy | null>(null);
  readonly editingPolicy = signal(false);
  readonly policyError = signal('');
  readonly policyBusy = signal(false);
  approvalThreshold = '';
  approvalSeparateDuties = false;
  approvalMultiStage = false;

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
  readonly shipping = signal<ShipmentHistory | null>(null);
  readonly shippingError = signal('');
  readonly shippingLoading = signal(false);
  readonly shipmentSelection = signal<Line[]>([]);
  shipUnits: Record<number, number | null> = {};
  shipReference = '';
  closeReason = '';
  readonly listError = signal('');
  readonly detailError = signal('');
  readonly notices = signal('');
  customerId: number | null = null;
  warehouse = '';
  draft: DraftLine[] = [{ productId: null, quantity: 1, discount: null }];

  readonly stateLabels: Record<State, string> = {
    QUOTATION: 'Quotation', APPROVED: 'Approved', ORDERED: 'Ordered', PARTIAL: 'Partially delivered', DELIVERED: 'Delivered', SHORT_CLOSED: 'Remainder closed', CANCELLED: 'Cancelled'
  };
  readonly actionLabels: Record<Action, string> = {
    approve: 'Approve quote', order: 'Place order', deliver: 'Deliver and post sales', ship: 'Record shipment', cancel: 'Cancel order', 'close-remainder': 'Close undelivered units'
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
    this.clearHistory(); this.clearShipping(); this.clearApproval();
    this.detailRequest = this.http.get<Detail>('/api/orders/' + id, { headers: this.auth() })
      .pipe(takeUntilDestroyed(this.destroy)).subscribe({
        next: response => this.show(response),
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
    this.clearHistory(); this.clearShipping(); this.clearApproval();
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

  private show(data: Detail): void {
    this.detail.set(data); this.loadApproval(data.order.id);
    if (['ORDERED','PARTIAL','DELIVERED','SHORT_CLOSED'].includes(data.order.state)) this.loadShipping();
  }

  private clearApproval(): void {
    this.approvalRequest?.unsubscribe(); this.approvalReview.set(null); this.approvalError.set('');
  }
  loadApproval(orderId: number): void {
    this.clearApproval(); this.approvalLoading.set(true);
    this.approvalRequest = this.http.get<ApprovalReview>('/api/orders/' + orderId + '/approval-review', {headers: this.auth()})
      .pipe(takeUntilDestroyed(this.destroy), finalize(() => this.approvalLoading.set(false))).subscribe({
        next: review => this.approvalReview.set(review),
        error: error => this.approvalError.set(this.explain(error, 'Unable to verify approval rules.'))
      });
  }
  openPolicy(): void {
    if (!this.canConfigureApproval || this.policyBusy() || this.detail() || this.editing()) return;
    this.editingPolicy.set(true); this.reloadPolicy();
  }
  reloadPolicy(): void {
    if (!this.canConfigureApproval || !this.editingPolicy()) return;
    this.policyRequest?.unsubscribe(); this.policyBusy.set(true); this.policyError.set(''); this.approvalPolicy.set(null);
    this.policyRequest = this.http.get<ApprovalPolicy>('/api/orders/approval-policy', {headers: this.auth()})
      .pipe(takeUntilDestroyed(this.destroy), finalize(() => this.policyBusy.set(false))).subscribe({
        next: policy => {
          this.approvalPolicy.set(policy); this.approvalThreshold = policy.escalationThreshold ?? '';
          this.approvalSeparateDuties = policy.separateDuties; this.approvalMultiStage = policy.multiStage;
        },
        error: error => this.policyError.set(this.explain(error, 'Unable to load approval rules.'))
      });
  }
  closePolicy(): void { if (!this.policyBusy()) this.editingPolicy.set(false); }
  savePolicy(): void {
    const policy = this.approvalPolicy();
    if (!this.canConfigureApproval || !policy || this.policyBusy()) return;
    const threshold = this.approvalThreshold.trim();
    if (threshold && (!/^\d{1,17}(\.\d{1,2})?$/.test(threshold) || !/[1-9]/.test(threshold))) {
      this.policyError.set('Enter a positive INR amount with up to two decimal places, or leave it blank.'); return;
    }
    if (this.approvalMultiStage && !threshold) {
      this.policyError.set('Set an owner approval threshold to require two-stage approval.'); return;
    }
    this.policyBusy.set(true); this.policyError.set('');
    this.http.put<ApprovalPolicy>('/api/orders/approval-policy', {
      version: policy.version, escalationThreshold: threshold || null, separateDuties: this.approvalSeparateDuties,
      multiStage: this.approvalMultiStage
    }, {headers: this.auth()}).pipe(takeUntilDestroyed(this.destroy), finalize(() => this.policyBusy.set(false))).subscribe({
      next: saved => { this.approvalPolicy.set(saved); this.editingPolicy.set(false); this.notices.set('Quotation approval policy saved.'); },
      error: error => this.policyError.set(this.explain(error, 'Unable to save approval rules. Reload before trying again.'))
    });
  }

  loadShipping(page = 0): void {
    const order = this.detail()?.order;
    if (!order || page < 0) return;
    this.shipmentRequest?.unsubscribe(); this.shippingError.set(''); this.shippingLoading.set(true);
    this.shipmentRequest = this.http.get<ShipmentHistory>('/api/orders/' + order.id + '/shipments', {
      headers: this.auth(), params: { page, size: 10 }
    }).pipe(takeUntilDestroyed(this.destroy), finalize(() => this.shippingLoading.set(false))).subscribe({
      next: history => this.shipping.set(history),
      error: error => this.shippingError.set(this.explain(error, 'Unable to load shipment progress.'))
    });
  }
  private clearShipping(): void {
    this.shipmentRequest?.unsubscribe(); this.shipping.set(null); this.shippingError.set(''); this.shipmentSelection.set([]);
  }
  progress(id: number): ShipmentProgress | undefined { return this.shipping()?.progress.find(line => line.lineId === id); }
  productName(id: number): string { return this.detail()?.lines.find(line => line.id === id)?.productName ?? ('Line #' + id); }

  reviewShipment(): void {
    const data = this.detail(), history = this.shipping();
    if (!data || !history || this.shippingLoading() || this.shippingError()) return;
    const shares: Line[] = [];
    this.detailError.set('');
    for (const line of data.lines) {
      const q = this.shipUnits[line.id] ?? 0;
      const remaining = this.progress(line.id)?.remaining ?? 0;
      if (!Number.isSafeInteger(q) || q < 0 || q > remaining) {
        this.detailError.set('Enter a whole number up to the remaining units for ' + line.productName + '.'); return;
      }
      if (q > 0) shares.push({ ...line, quantity: q });
    }
    if (!shares.length || !/^[A-Za-z0-9][A-Za-z0-9._:-]{0,79}$/.test(this.shipReference.trim())) {
      this.detailError.set('Enter the shipment reference and at least one positive quantity.'); return;
    }
    this.deliveryAllocations.set(null); this.shipmentSelection.set(shares);
  }

  editShipment(): void { this.shipmentSelection.set([]); this.deliveryAllocations.set(null); }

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
        this.editing.set(false); this.editingExisting.set(false); this.show(result); this.page.set(0); this.load();
        if (this.history() !== null) this.loadHistory();
      }, header ? 'PUT' : 'POST');
  }

  advance(state: State): Action | null {
    if (state === 'QUOTATION' && (!this.canApprove || !this.approvalReview()?.permitted)) return null;
    if ((state === 'ORDERED' || state === 'PARTIAL') && !this.canShip) return null;
    return ({ QUOTATION: 'approve', APPROVED: 'order', ORDERED: 'deliver', PARTIAL: 'ship', DELIVERED: null, SHORT_CLOSED: null, CANCELLED: null } satisfies Record<State, Action | null>)[state];
  }

  actionLabel(action: Action): string {
    if (action === 'approve') {
      const stage = this.approvalReview()?.nextStage;
      if (stage === 'INITIAL') return 'Record initial approval';
      if (stage === 'FINAL') return 'Give final approval';
    }
    return this.actionLabels[action];
  }

  canCloseRemainder(): boolean {
    return this.canClose && this.detail()?.order.state === 'PARTIAL' && !this.shippingLoading()
      && !this.shippingError() && !!this.shipping()?.progress.some(line => line.remaining > 0);
  }

  ask(action: Action): void {
    if (!this.canManage || this.busy() || (action === 'approve' && (!this.canApprove || !this.approvalReview()?.permitted))
        || ((action === 'deliver' || action === 'ship') && !this.canShip)) return;
    this.detailError.set('');
    this.deliveryAllocations.set(null);
    if (action === 'ship') {
      this.shipUnits = {}; this.shipReference = ''; this.shipmentSelection.set([]);
      if (!this.shipping()) this.loadShipping();
    }
    if (action === 'close-remainder') {
      if (!this.canCloseRemainder()) return;
      this.closeReason = '';
    }
    this.pendingAction.set(action);
  }

  proceed(): void {
    const action = this.pendingAction(), header = this.detail()?.order;
    if (!this.canManage || !action || !header || this.busy() || (action === 'approve' && !this.canApprove) || ((action === 'deliver' || action === 'ship') && !this.canShip)) return;
    const allocations = this.deliveryAllocations();
    if (action === 'ship') {
      const chosen = this.shipmentSelection();
      if (!chosen.length || allocations === null) return;
      this.busy.set(true); this.detailError.set('');
      this.http.post<Shipment>('/api/orders/' + header.id + '/shipments', {
        reference: this.shipReference, lines: chosen.map(l => ({lineId: l.id, quantity: l.quantity})), allocations
      }, {headers: this.auth()}).pipe(takeUntilDestroyed(this.destroy), finalize(() => this.busy.set(false))).subscribe({
        next: shipment => { this.notices.set('Shipment ' + shipment.reference + ' posted.'); this.inspect(header.id); this.load(); },
        error: error => this.detailError.set(this.explain(error, 'Could not confirm the shipment. Reuse the same reference for an exact retry.'))
      });
      return;
    }
    if (action === 'deliver' && allocations === null) return;
    if (action === 'close-remainder' && (!this.canCloseRemainder() || !this.closeReason.trim() || this.closeReason.length > 500)) return;
    const review = this.approvalReview();
    if (action === 'approve' && (!review?.permitted || !review.nextStage)) return;
    const body = action === 'approve' ? {version:header.version,policyVersion:review?.policyVersion,stage:review?.nextStage}
      : action === 'deliver' ? {allocations}
      : action === 'close-remainder' ? {version:header.version,reason:this.closeReason.trim()} : {};
    this.send('/api/orders/' + header.id + '/' + action, body, result => {
      if (action === 'close-remainder') {
        this.notices.set('Undelivered units closed. Posted shipments were not changed.'); this.clearShipping();
      }
      if (action === 'approve' && review?.nextStage === 'INITIAL') {
        this.notices.set('Initial approval recorded. A different owner or administrator must give final approval.');
      }
      this.show(result); this.pendingAction.set(null); this.load();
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
