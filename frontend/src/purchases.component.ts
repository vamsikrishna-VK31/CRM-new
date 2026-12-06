import { CurrencyPipe, DatePipe } from '@angular/common';
import { HttpClient, HttpErrorResponse, HttpHeaders, HttpParams } from '@angular/common/http';
import { Component, DestroyRef, Input, OnInit, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { Subscription, finalize } from 'rxjs';

type Page<T> = { content: T[]; totalPages: number; totalElements: number };
type PurchaseStatus = 'DRAFT' | 'ORDERED' | 'RECEIVED';
type Vendor = { id: number; code: string; name: string; email: string | null; phone: string | null };
type Product = { id: number; sku: string; name: string; active: boolean; unitCost: number };
type Purchase = { id: number; reference: string; vendor: string; warehouse: string; status: PurchaseStatus; subtotal: number; createdAt: string; receivedAt: string | null };
type Line = { productId: number | null; quantity: number; unitCost: number | null };
type OrderDetail = { order: Purchase; lines: OrderLine[] };
type OrderLine = { productId: number; sku: string; product: string; quantity: number; unitCost: number; returnedQuantity: number; returnableQuantity: number };
type PurchaseReturn = { id: number; reference: string; reason: string; subtotal: number; recordedAt: string;
  lines: { productId: number; sku: string; product: string; quantity: number; unitCost: number }[] };
const PAGE_SIZE = 25;

@Component({
  selector: 'crm-purchases',
  imports: [FormsModule, CurrencyPipe, DatePipe, MatButtonModule],
  templateUrl: './purchases.component.html',
  styleUrl: './purchases.component.css'
})
export class PurchasesComponent implements OnInit {
  @Input({ required: true }) token = '';
  private readonly http = inject(HttpClient);
  private readonly destroy = inject(DestroyRef);
  private listRequest?: Subscription;
  private detailRequest?: Subscription;
  private returnListRequest?: Subscription;

  readonly orders = signal<Purchase[]>([]);
  readonly vendors = signal<Vendor[]>([]);
  readonly options = signal<Product[]>([]);
  readonly page = signal(0);
  readonly totalPages = signal(0);
  readonly vendorPage = signal(0);
  readonly vendorPages = signal(0);
  readonly productPage = signal(0);
  readonly productPages = signal(0);
  readonly vendorOptions = signal<Vendor[]>([]);
  readonly loading = signal(false);
  readonly busy = signal(false);
  readonly form = signal<'vendor' | 'purchase' | null>(null);
  readonly detail = signal<OrderDetail | null>(null);
  readonly returns = signal<PurchaseReturn[]>([]);
  readonly returnPage = signal(0);
  readonly returnPages = signal(0);
  readonly returnEditor = signal(false);
  readonly loadingReturns = signal(false);
  returnReference = '';
  returnReason = '';
  returnQuantities: Record<number, number | null> = {};
  readonly confirmation = signal<{ id: number; action: 'order' | 'receive' } | null>(null);
  readonly notice = signal('');
  readonly error = signal('');
  readonly lookupError = signal('');
  readonly statusText: Record<PurchaseStatus, string> = { DRAFT: 'Draft', ORDERED: 'Ordered', RECEIVED: 'Received' };
  vendorForm = { code: '', name: '', email: '', phone: '' };
  reference = '';
  warehouse = '';
  vendorId: number | null = null;
  lines: Line[] = [this.blankLine()];

  ngOnInit(): void {
    this.loadOrders();
    this.loadVendors(0);
  }

  get subtotal(): number {
    return this.lines.reduce((sum, line) => sum + (Number(line.quantity) || 0) * Math.round((Number(line.unitCost) || 0) * 100), 0) / 100;
  }

  openForm(kind: 'vendor' | 'purchase'): void {
    if (this.busy()) return;
    this.error.set('');
    this.notice.set('');
    this.lookupError.set('');
    this.confirmation.set(null);
    this.form.set(kind);
    if (kind === 'vendor') this.vendorForm = { code: '', name: '', email: '', phone: '' };
    else {
      this.reference = '';
      this.warehouse = '';
      this.vendorId = null;
      this.lines = [this.blankLine()];
      this.options.set([]);
      this.vendorOptions.set([]);
      this.loadProducts(0);
      this.loadVendorOptions(0);
    }
  }

  closeForm(): void { if (!this.busy()) this.form.set(null); }
  addLine(): void { if (this.lines.length < 50) this.lines.push(this.blankLine()); }
  removeLine(i: number): void { if (this.lines.length > 1) this.lines.splice(i, 1); }
  selectProduct(line: Line, id: number | null): void {
    line.productId = id;
    line.unitCost = this.options().find(product => product.id === id)?.unitCost ?? null;
  }

  loadOrders(): void {
    this.listRequest?.unsubscribe();
    this.loading.set(true);
    this.listRequest = this.http.get<Page<Purchase>>('/api/purchases', this.query(this.page()))
      .pipe(takeUntilDestroyed(this.destroy), finalize(() => this.loading.set(false)))
      .subscribe({
        next: data => { this.orders.set(data.content); this.totalPages.set(data.totalPages); },
        error: err => this.error.set(this.message(err, 'Could not load purchase orders.'))
      });
  }

  movePage(delta: number): void {
    const page = this.page() + delta;
    if (page < 0 || page >= this.totalPages()) return;
    this.page.set(page);
    this.loadOrders();
  }

  loadVendors(page: number): void {
    this.http.get<Page<Vendor>>('/api/vendors', this.query(page))
      .pipe(takeUntilDestroyed(this.destroy))
      .subscribe({
        next: data => { this.vendors.set(data.content); this.vendorPage.set(page); this.vendorPages.set(data.totalPages); },
        error: err => this.error.set(this.message(err, 'Could not load vendors.'))
      });
  }

  loadVendorOptions(page: number): void {
    this.http.get<Page<Vendor>>('/api/vendors', this.query(page, 100))
      .pipe(takeUntilDestroyed(this.destroy))
      .subscribe({
        next: data => {
          this.vendorOptions.update(previous => this.merge(previous, data.content));
          this.vendorLookupPage.set(page);
          this.vendorLookupPages.set(data.totalPages);
        },
        error: err => this.lookupError.set(this.message(err, 'Could not load vendor choices.'))
      });
  }

  readonly vendorLookupPage = signal(0);
  readonly vendorLookupPages = signal(0);

  loadProducts(page: number): void {
    this.http.get<Page<Product>>('/api/products', this.query(page, 100))
      .pipe(takeUntilDestroyed(this.destroy))
      .subscribe({
        next: data => {
          this.options.update(previous => this.merge(previous, data.content.filter(product => product.active)));
          this.productPage.set(page);
          this.productPages.set(data.totalPages);
        },
        error: err => this.lookupError.set(this.message(err, 'Could not load product choices.'))
      });
  }

  saveVendor(): void {
    if (this.busy() || !this.vendorForm.code.trim() || !this.vendorForm.name.trim()) return;
    this.write<Vendor>('/api/vendors', this.vendorForm, vendor => {
      this.form.set(null);
      this.notice.set(vendor.name + ' added.');
      this.loadVendors(0);
    }, 'Could not add vendor. Check that the code is unique and the contact details are valid.');
  }

  savePurchase(): void {
    if (this.busy()) return;
    const ids = new Set(this.lines.map(line => line.productId));
    if (ids.size !== this.lines.length) {
      this.error.set('List each product once. Combine quantities on that line.');
      return;
    }
    if (!this.vendorId || !this.reference.trim() || !this.warehouse.trim() ||
        this.lines.some(line => !line.productId || !Number.isSafeInteger(line.quantity) || line.quantity < 1 ||
          line.quantity > 1_000_000 || line.unitCost == null || !Number.isFinite(line.unitCost) || line.unitCost < 0)) {
      this.error.set('Choose a vendor and complete the reference, warehouse and every product line.');
      return;
    }
    this.write<OrderDetail>('/api/purchases', {
      vendorId: this.vendorId, warehouse: this.warehouse, reference: this.reference, lines: this.lines
    }, result => {
      this.form.set(null);
      this.detail.set(result);
      this.notice.set(result.order.reference + ' saved as a draft.');
      this.page.set(0);
      this.loadOrders();
    }, 'Could not create draft. Check that the reference is unique and product details are valid.');
  }

  openOrder(id: number): void {
    if (this.busy()) return;
    this.closeOrder();
    this.error.set('');
    this.loadOrder(id);
  }

  closeOrder(): void {
    if (this.busy()) return;
    this.detailRequest?.unsubscribe();
    this.returnListRequest?.unsubscribe();
    this.confirmation.set(null);
    this.detail.set(null);
    this.returnEditor.set(false);
    this.returns.set([]);
    this.returnPages.set(0);
    this.returnPage.set(0);
  }

  private loadOrder(id: number): void {
    this.detailRequest?.unsubscribe();
    this.detailRequest = this.http.get<OrderDetail>('/api/purchases/' + id, { headers: this.headers() })
      .pipe(takeUntilDestroyed(this.destroy))
      .subscribe({
        next: data => {
          this.detail.set(data);
          if (data.order.status === 'RECEIVED') this.readReturns(id, 0);
        },
        error: err => this.error.set(this.message(err, 'Could not load that order.'))
      });
  }

  readReturns(id: number, page: number): void {
    this.returnListRequest?.unsubscribe();
    this.loadingReturns.set(true);
    this.returnListRequest = this.http.get<Page<PurchaseReturn>>('/api/purchases/' + id + '/returns', this.query(page))
      .pipe(takeUntilDestroyed(this.destroy), finalize(() => this.loadingReturns.set(false)))
      .subscribe({
        next: data => { this.returns.set(data.content); this.returnPage.set(page); this.returnPages.set(data.totalPages); },
        error: err => this.error.set(this.message(err, 'Could not load return history.'))
      });
  }

  startReturn(): void {
    if (this.busy()) return;
    this.returnReference = '';
    this.returnReason = '';
    this.returnQuantities = {};
    this.error.set('');
    this.notice.set('');
    this.returnEditor.set(true);
  }

  hasReturnable(order: OrderDetail): boolean { return order.lines.some(line => line.returnableQuantity > 0); }

  saveReturn(order: OrderDetail): void {
    if (this.busy() || !this.returnReference.trim() || !this.returnReason.trim()) return;
    const lines = order.lines.flatMap(line => {
      const quantity = this.returnQuantities[line.productId];
      return quantity ? [{ productId: line.productId, quantity }] : [];
    });
    if (!lines.length || lines.some(line => !Number.isSafeInteger(line.quantity) || line.quantity < 1 ||
      line.quantity > (order.lines.find(row => row.productId === line.productId)?.returnableQuantity ?? 0))) {
      this.error.set('Enter a whole number within the returnable quantity for at least one product.');
      return;
    }
    this.write<PurchaseReturn>('/api/purchases/' + order.order.id + '/returns', {
      reference: this.returnReference, reason: this.returnReason, lines
    }, result => {
      this.returnEditor.set(false);
      this.notice.set('Return ' + result.reference + ' recorded. Stock has been updated; no refund was issued.');
      this.loadOrder(order.order.id);
    }, 'Could not record the return. Check stock on hand, remaining units, and the unique return reference.');
  }

  askTransition(id: number, action: 'order' | 'receive'): void { this.confirmation.set({ id, action }); }

  confirmTransition(): void {
    const request = this.confirmation();
    if (!request || this.busy()) return;
    this.write<OrderDetail>('/api/purchases/' + request.id + '/' + request.action, {}, result => {
      this.detail.set(result);
      if (result.order.status === 'RECEIVED') this.readReturns(result.order.id, 0);
      this.confirmation.set(null);
      this.notice.set(request.action === 'receive'
        ? result.order.reference + ' received. Stock was added to ' + result.order.warehouse + '.'
        : result.order.reference + ' marked ordered. No stock has been added.');
      this.loadOrders();
    }, 'Could not update the order. Reload it to check its current status and confirm every product is still active.');
  }

  private headers(): HttpHeaders { return new HttpHeaders({ Authorization: 'Bearer ' + this.token }); }
  private query(page: number, size = PAGE_SIZE) {
    return { headers: this.headers(), params: new HttpParams().set('page', page).set('size', size) };
  }
  private blankLine(): Line { return { productId: null, quantity: 1, unitCost: null }; }
  private merge<T extends { id: number }>(current: T[], incoming: T[]): T[] {
    return [...new Map([...current, ...incoming].map(entry => [entry.id, entry])).values()];
  }
  private message(err: HttpErrorResponse, fallback: string): string {
    return err.status === 401 ? 'Your session expired. Sign in again to continue.' :
      err.status === 403 ? 'You do not have permission to do this.' : fallback;
  }
  private write<T>(url: string, body: unknown, next: (response: T) => void, errorMessage: string): void {
    this.busy.set(true);
    this.error.set('');
    this.notice.set('');
    this.http.post<T>(url, body, { headers: this.headers() })
      .pipe(takeUntilDestroyed(this.destroy), finalize(() => this.busy.set(false)))
      .subscribe({ next, error: err => this.error.set(this.message(err, errorMessage)) });
  }
}
