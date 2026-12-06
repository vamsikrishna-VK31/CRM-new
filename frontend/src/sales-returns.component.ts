import { CurrencyPipe, DatePipe } from '@angular/common';
import { HttpClient, HttpErrorResponse, HttpHeaders } from '@angular/common/http';
import { A11yModule } from '@angular/cdk/a11y';
import { Component, DestroyRef, Input, OnChanges, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { Subscription, finalize } from 'rxjs';

type Return = { id: number; creditNumber: string; reference: string; saleId: number; productId: number;
  warehouse: string; quantity: number; subtotal: number; tax: number; total: number; reason: string;
  recordedAt: string; recordedBy: string };
type Sale = { id: number; reference: string; warehouse: string; quantity: number; total: number; paid: number; credited: number };
type Page<T> = { content: T[]; totalElements: number; totalPages: number };
const PAGE_SIZE = 25;

@Component({
  selector: 'crm-sales-returns',
  imports: [FormsModule, CurrencyPipe, DatePipe, MatButtonModule, A11yModule],
  templateUrl: './sales-returns.component.html',
  styleUrl: './sales-returns.component.css'
})
export class SalesReturnsComponent implements OnChanges {
  @Input({ required: true }) token = '';
  @Input() canPost = false;
  private readonly http = inject(HttpClient);
  private readonly destroy = inject(DestroyRef);
  private listRequest?: Subscription;
  readonly returns = signal<Return[]>([]);
  readonly sales = signal<Sale[]>([]);
  readonly page = signal(0);
  readonly totalPages = signal(0);
  readonly total = signal(0);
  readonly loading = signal(false);
  readonly editing = signal(false);
  readonly saving = signal(false);
  readonly error = signal('');
  readonly formError = signal('');
  readonly announcement = signal('');
  saleId: number | null = null;
  quantity = 1;
  reference = '';
  reason = '';
  confirmed = false;

  ngOnChanges(): void {
    if (this.token) { this.page.set(0); this.load(); }
  }
  load(): void {
    this.listRequest?.unsubscribe();
    this.error.set(''); this.loading.set(true);
    this.listRequest = this.http.get<Page<Return>>('/api/sales-returns', {
      headers: this.headers(), params: { page: this.page(), size: PAGE_SIZE }
    }).pipe(takeUntilDestroyed(this.destroy), finalize(() => this.loading.set(false))).subscribe({
      next: result => { this.returns.set(result.content); this.total.set(result.totalElements); this.totalPages.set(result.totalPages); },
      error: e => this.error.set(this.explain(e, 'Unable to load sales returns.'))
    });
  }
  move(by: number): void {
    const target = this.page() + by;
    if (this.loading() || target < 0 || target >= this.totalPages()) return;
    this.page.set(target); this.load();
  }
  open(): void {
    if (!this.canPost || this.saving()) return;
    this.saleId = null; this.quantity = 1; this.reference = ''; this.reason = ''; this.confirmed = false;
    this.formError.set(''); this.announcement.set(''); this.editing.set(true); this.sales.set([]);
    this.http.get<Page<Sale>>('/api/sales', { headers: this.headers(), params: { size: 100 } })
      .pipe(takeUntilDestroyed(this.destroy)).subscribe({ next: value => this.sales.set(value.content), error: () => this.sales.set([]) });
  }
  close(): void { if (!this.saving()) this.editing.set(false); }
  matchingSale(): Sale | undefined { return this.sales().find(item => item.id === this.saleId); }
  outstanding(sale: Sale): number { return sale.total - sale.paid - (sale.credited || 0); }

  post(): void {
    if (!this.canPost || this.saving()) return;
    this.formError.set('');
    if (this.saleId === null || !Number.isSafeInteger(this.saleId) || this.saleId < 1 ||
        !Number.isSafeInteger(this.quantity) || this.quantity < 1 || this.quantity > 1_000_000_000 ||
        !/^[A-Za-z0-9][A-Za-z0-9._:-]{0,79}$/.test(this.reference.trim()) ||
        !this.reason.trim() || !this.confirmed) {
      this.formError.set('Check sale ID, quantity, reference, reason, and goods receipt confirmation.'); return;
    }
    this.saving.set(true);
    this.http.post<Return>('/api/sales-returns', {
      saleId: this.saleId, quantity: this.quantity, reference: this.reference, reason: this.reason
    }, { headers: this.headers() }).pipe(takeUntilDestroyed(this.destroy), finalize(() => this.saving.set(false))).subscribe({
      next: result => {
        this.announcement.set(result.creditNumber + ' recorded. No cash refund was sent.');
        this.editing.set(false); this.page.set(0); this.load();
      },
      error: error => this.formError.set(this.explain(error, 'Unable to record the return. Refresh before retrying; reuse the same reference for the same return.'))
    });
  }
  private headers(): HttpHeaders { return new HttpHeaders({ Authorization: 'Bearer ' + this.token }); }
  private explain(error: HttpErrorResponse, fallback: string): string {
    return typeof error.error?.detail === 'string' ? error.error.detail : fallback;
  }
}
