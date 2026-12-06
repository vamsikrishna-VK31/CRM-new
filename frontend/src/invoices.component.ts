import { CurrencyPipe, NgTemplateOutlet } from '@angular/common';
import { HttpClient, HttpErrorResponse, HttpHeaders } from '@angular/common/http';
import { Component, DestroyRef, Input, OnChanges, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { A11yModule } from '@angular/cdk/a11y';
import { MatButtonModule } from '@angular/material/button';
import { Subscription, finalize } from 'rxjs';
import { CustomerRefundsComponent } from './customer-refunds.component';

type InvoiceStatus = 'OPEN' | 'PART_PAID' | 'PAID' | 'CREDITED';
type Invoice = {
  id: number; number: string; saleId: number; saleReference: string; customerId: number; buyerName?: string | null;
  issuedDate: string; dueDate: string; subtotal: number; tax: number; total: number;
  paid: number; credited: number; outstanding: number; status: InvoiceStatus; overdue: boolean;
  lines: {saleId:number; saleReference:string; productId:number; quantity:number; total:number; outstanding:number; itemName?:string|null; itemSku?:string|null}[];
};
type Page<T> = { content: T[]; totalElements: number; totalPages: number };
type SaleChoice = { id: number; reference: string; total: number; paid: number };
const PAGE_SIZE = 25;
type BalanceFilter = 'ALL' | 'OUTSTANDING' | 'OVERDUE';

@Component({
  selector: 'crm-invoices',
  imports: [CurrencyPipe, NgTemplateOutlet, FormsModule, A11yModule, MatButtonModule, CustomerRefundsComponent],
  templateUrl: './invoices.component.html',
  styleUrl: './invoices.component.css'
})
export class InvoicesComponent implements OnChanges {
  @Input({ required: true }) token = '';
  @Input() canIssue = true;
  @Input() canRefund = false;
  @Input() canPay = false;
  readonly cashInvoice = signal<Invoice | null>(null);
  readonly cashSaving = signal(false);
  readonly cashError = signal('');
  cashSaleId: number | null = null;
  cashAmount: number | null = null;
  cashReference = '';

  private readonly http = inject(HttpClient);
  private readonly destroy = inject(DestroyRef);
  private listRequest?: Subscription;
  private saleRequest?: Subscription;

  readonly rows = signal<Invoice[]>([]);
  readonly saleChoices = signal<SaleChoice[]>([]);
  readonly page = signal(0);
  readonly totalPages = signal(0);
  readonly count = signal(0);
  readonly loading = signal(false);
  readonly saving = signal(false);
  readonly editing = signal(false);
  readonly error = signal('');
  readonly issueError = signal('');
  readonly success = signal('');
  readonly downloading = signal<number | null>(null);
  readonly downloadError = signal('');
  saleId: number | null = null;
  dueDate = '';
  consolidate = false;
  saleIds = '';
  searchDraft = '';
  balanceDraft: BalanceFilter = 'ALL';
  private readonly filter = signal<{ q: string; balance: BalanceFilter }>({ q: '', balance: 'ALL' });
  readonly filtered = () => this.filter().q !== '' || this.filter().balance !== 'ALL';

  ngOnChanges(): void {
    if (!this.token) return;
    this.page.set(0);
    this.load();
  }

  load(): void {
    this.listRequest?.unsubscribe();
    this.loading.set(true);
    this.error.set('');
    this.listRequest = this.http.get<Page<Invoice>>('/api/invoices', {
      headers: this.headers(), params: { page: this.page(), size: PAGE_SIZE, ...this.filter() }
    }).pipe(takeUntilDestroyed(this.destroy), finalize(() => this.loading.set(false))).subscribe({
      next: value => {
        const last = Math.max(0, value.totalPages - 1);
        if (this.page() > last) {
          this.page.set(last);
          this.load();
          return;
        }
        this.rows.set(value.content);
        this.count.set(value.totalElements);
        this.totalPages.set(value.totalPages);
      },
      error: error => this.error.set(this.errorMessage(error, 'Unable to load invoices.'))
    });
  }

  applyFilter(): void {
    this.filter.set({ q: this.searchDraft.trim(), balance: this.balanceDraft });
    this.page.set(0);
    this.load();
  }

  clearFilter(): void {
    this.searchDraft = '';
    this.balanceDraft = 'ALL';
    this.applyFilter();
  }

  move(by: number): void {
    const next = this.page() + by;
    if (this.loading() || next < 0 || next >= this.totalPages()) return;
    this.page.set(next);
    this.load();
  }

  open(): void {
    if (!this.canIssue || this.saving()) return;
    this.saleId = null;
    this.saleIds = '';
    this.consolidate = false;
    this.dueDate = '';
    this.issueError.set('');
    this.success.set('');
    this.editing.set(true);
    this.saleChoices.set([]);
    this.saleRequest?.unsubscribe();
    this.saleRequest = this.http.get<Page<SaleChoice>>('/api/sales', {
      headers: this.headers(), params: { page: 0, size: 100 }
    }).pipe(takeUntilDestroyed(this.destroy)).subscribe({
      next: value => this.saleChoices.set(value.content),
      error: () => this.saleChoices.set([])
    });
  }

  close(): void {
    if (!this.saving()) this.editing.set(false);
  }

  issue(): void {
    if (!this.canIssue || this.saving()) return;
    const ids=this.consolidate ? this.saleIds.trim().split(/[\s,]+/).map(id=>/^[0-9]+$/.test(id)?Number(id):NaN) : [this.saleId];
    if (ids.some(id=>id===null||!Number.isSafeInteger(id)||id<=0)
        || (this.consolidate&&(ids.length<2||ids.length>30||new Set(ids).size!==ids.length))) {
      this.issueError.set(this.consolidate?'Enter 2–30 distinct posted sale IDs.':'Enter a valid posted sale ID.');
      return;
    }
    this.saving.set(true);
    this.issueError.set('');
    const body = { ...(this.consolidate ? {saleIds:ids} : {saleId:ids[0]}),
      ...(this.dueDate ? { dueDate: this.dueDate } : {}) };
    this.http.post<Invoice>('/api/invoices'+(this.consolidate?'/consolidated':''), body, { headers: this.headers() })
      .pipe(takeUntilDestroyed(this.destroy), finalize(() => this.saving.set(false))).subscribe({
        next: invoice => {
          this.success.set(invoice.number + ' issued.');
          this.editing.set(false);
          this.page.set(0);
          this.load();
        },
        error: error => this.issueError.set(this.errorMessage(error, 'Unable to issue the invoice. Refresh the invoice list before retrying.'))
      });
  }

  openCash(invoice: Invoice): void {
    if (!this.canPay || this.cashSaving() || invoice.outstanding <= 0) return;
    const open = invoice.lines.filter(line => line.outstanding > 0);
    this.cashSaleId = open.length === 1 ? open[0].saleId : null;
    this.cashAmount = null;
    this.cashReference = '';
    this.cashError.set('');
    this.success.set('');
    this.cashInvoice.set(invoice);
  }

  closeCash(): void {
    if (!this.cashSaving()) this.cashInvoice.set(null);
  }

  cashLimit(): number {
    return this.cashInvoice()?.lines.find(line => line.saleId === this.cashSaleId)?.outstanding ?? 0;
  }

  recordCash(): void {
    const invoice = this.cashInvoice();
    if (!invoice || !this.canPay || this.cashSaving()) return;
    const sale = this.cashSaleId, amount = this.cashAmount, reference = this.cashReference.trim();
    if (sale === null || amount === null || !Number.isFinite(amount) || amount <= 0 ||
        amount > this.cashLimit() || !reference || reference.length > 80) {
      this.cashError.set('Choose an unpaid sale and enter cash received within its outstanding balance.');
      return;
    }
    this.cashSaving.set(true);
    this.cashError.set('');
    this.http.post('/api/sales/' + sale + '/payments', {reference, amount, method: 'CASH'}, {headers: this.headers()})
      .pipe(takeUntilDestroyed(this.destroy), finalize(() => this.cashSaving.set(false))).subscribe({
        next: () => {
          this.cashInvoice.set(null);
          this.success.set('Cash payment recorded for ' + invoice.number + '.');
          this.load();
        },
        error: error => this.cashError.set(this.errorMessage(error,
          'Could not verify the receipt. Retry with the same sale, amount and reference to avoid a duplicate.'))
      });
  }

  download(invoice: Invoice): void {
    if (this.downloading() !== null) return;
    this.downloading.set(invoice.id);
    this.downloadError.set('');
    this.http.get('/api/invoices/' + invoice.id + '/pdf', { headers: this.headers(), responseType: 'blob' })
      .pipe(takeUntilDestroyed(this.destroy), finalize(() => this.downloading.set(null))).subscribe({
        next: pdf => {
          const anchor = document.createElement('a');
          const url = URL.createObjectURL(pdf);
          anchor.href = url;
          anchor.download = (/^[A-Za-z0-9][A-Za-z0-9_-]{0,39}$/.test(invoice.number)
            ? invoice.number : 'invoice-' + invoice.id) + '.pdf';
          document.body.appendChild(anchor);
          try { anchor.click(); }
          finally {
            anchor.remove();
            window.setTimeout(() => URL.revokeObjectURL(url), 1000);
          }
        },
        error: error => this.downloadError.set(this.errorMessage(error,
          'Unable to download the invoice PDF. Refresh before retrying.'))
      });
  }

  chooseSale(id: string): void { this.saleId = id === '' ? null : Number(id); }

  label(invoice: Invoice): string {
    if (invoice.overdue) return 'Overdue';
    return { OPEN: 'Open', PART_PAID: 'Part paid', PAID: 'Paid', CREDITED: 'Settled with credit' }[invoice.status];
  }

  private headers(): HttpHeaders {
    return new HttpHeaders({ Authorization: 'Bearer ' + this.token });
  }

  private errorMessage(error: HttpErrorResponse, fallback: string): string {
    if (error.status === 403) return 'Your role does not have permission for this invoice action.';
    const detail = error.error?.detail;
    return typeof detail === 'string' && detail.trim() ? detail : fallback;
  }
}
