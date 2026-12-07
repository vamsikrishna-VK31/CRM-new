import { CurrencyPipe } from '@angular/common';
import { HttpClient, HttpErrorResponse, HttpHeaders } from '@angular/common/http';
import { A11yModule } from '@angular/cdk/a11y';
import { Component, DestroyRef, Input, inject, OnChanges, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { finalize, Subscription } from 'rxjs';

const LABELS = { OPEN: 'Open', CONTACTED: 'Contacted', PROMISE_TO_PAY: 'Promise to pay', DISPUTED: 'Disputed' };
const AGES = { NOT_DUE: 'Not yet due', DUE_TODAY: 'Due today', DAYS_1_30: '1–30 days', DAYS_31_60: '31–60 days',
  DAYS_61_90: '61–90 days', OVER_90: 'Over 90 days' };

type FollowUp = {
  version: number; assignee: string | null; nextActionDate: string | null; status: keyof typeof LABELS;
  note: string | null; updatedAt: string; updatedBy: string;
};
type InvoiceRow = {
  invoiceId: number; invoiceNumber: string; customerName: string; dueDate: string; total: number; paid: number;
  credited: number; outstanding: number; ageBucket: keyof typeof AGES; daysOverdue: number; followUp: FollowUp | null;
};
type Page = { rows: InvoiceRow[]; hasNext: boolean };
type Filter = 'ALL' | 'OVERDUE' | 'ACTION_DUE';

@Component({
  selector: 'crm-collections',
  imports: [CurrencyPipe, FormsModule, MatButtonModule, A11yModule],
  templateUrl: './collections.component.html',
  styles: [`
  .collection-filters { display: flex; flex-wrap: wrap; gap: .45rem; padding: 0 1rem .8rem; }
  .collection-filters button[aria-pressed="true"] { outline: 2px solid currentColor; outline-offset: -2px; }
  .secondary { display: block; color: var(--muted,inherit); font-size: .8rem; }
  .overdue { font-weight: 650; }
  textarea { resize: vertical; }
  `]
})
export class CollectionsComponent implements OnChanges {
  @Input({ required: true }) token = '';
  @Input() editable = true;
  private readonly http = inject(HttpClient);
  private readonly destroy = inject(DestroyRef);
  private request?: Subscription;
  readonly age = AGES;
  readonly stages = Object.entries(LABELS);
  readonly stage = LABELS;
  readonly filter = signal<Filter>('ALL');
  readonly rows = signal<InvoiceRow[]>([]);
  readonly page = signal(0);
  readonly hasNext = signal(false);
  readonly loading = signal(false);
  readonly error = signal('');
  readonly editError = signal('');
  readonly success = signal('');
  readonly editing = signal<InvoiceRow | null>(null);
  readonly saving = signal(false);
  assignee = '';
  nextActionDate = '';
  status: keyof typeof LABELS = 'OPEN';
  note = '';

  ngOnChanges(): void { if (this.token) this.load(); }

  toggle(filter: Filter): void {
    this.filter.set(filter);
    this.page.set(0);
    this.success.set('');
    this.load();
  }

  move(amount: number): void {
    if (this.loading() || this.page() + amount < 0 || (amount > 0 && !this.hasNext())) return;
    this.page.update(page => page + amount);
    this.load();
  }

  load(): void {
    this.request?.unsubscribe();
    this.loading.set(true);
    this.error.set('');
    this.request = this.http.get<Page>('/api/collections', {
      headers: this.headers(), params: { page: this.page(), size: 25, filter: this.filter() }
    }).pipe(takeUntilDestroyed(this.destroy), finalize(() => this.loading.set(false))).subscribe({
      next: result => { this.rows.set(result.rows); this.hasNext.set(result.hasNext); },
      error: failure => { this.rows.set([]); this.error.set(this.message(failure, 'Unable to load collections.')); }
    });
  }

  open(row: InvoiceRow): void {
    this.editError.set('');
    this.success.set('');
    this.assignee = row.followUp?.assignee ?? '';
    this.nextActionDate = row.followUp?.nextActionDate ?? '';
    this.status = row.followUp?.status ?? 'OPEN';
    this.note = row.followUp?.note ?? '';
    this.editing.set(row);
  }

  close(): void { if (!this.saving()) this.editing.set(null); }

  save(): void {
    const row = this.editing();
    if (!row || this.saving()) return;
    this.saving.set(true);
    this.editError.set('');
    this.http.put<FollowUp>('/api/collections/' + row.invoiceId + '/follow-up', {
      version: row.followUp?.version ?? null,
      assignee: this.assignee.trim() || null,
      nextActionDate: this.nextActionDate || null,
      status: this.status,
      note: this.note.trim() || null
    }, { headers: this.headers() }).pipe(takeUntilDestroyed(this.destroy), finalize(() => this.saving.set(false))).subscribe({
      next: () => { this.editing.set(null); this.success.set('Follow-up saved for ' + row.invoiceNumber + '.'); this.load(); },
      error: failure => this.editError.set(this.message(failure, 'Unable to save the follow-up.'))
    });
  }

  private headers(): HttpHeaders { return new HttpHeaders({ Authorization: 'Bearer ' + this.token }); }
  private message(error: HttpErrorResponse, fallback: string): string {
    if (error.status === 403) return 'Your role does not have access to this collection action.';
    if (error.status === 409) return 'The invoice or follow-up changed. Close and refresh before retrying.';
    const detail = error.error?.detail ?? error.error?.message;
    return typeof detail === 'string' && detail.trim() ? detail : fallback;
  }
}
