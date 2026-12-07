import { CurrencyPipe, DecimalPipe } from '@angular/common';
import { HttpClient, HttpHeaders, HttpParams } from '@angular/common/http';
import { Component, DestroyRef, Input, OnInit, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { Subscription, finalize } from 'rxjs';

type Page<T> = { content: T[]; totalPages: number; totalElements: number };
type Warehouse = {
  code: string; name: string; location: string; contactName: string | null;
  contactEmail: string | null; active: boolean; version: number | null;
};
type Stock = { productId: number; sku: string; product: string; active: boolean; quantity: number; unitCost: number; valuation: number };
type WarehouseStock = { code: string; registered: boolean; stock: Page<Stock> };

@Component({
  selector: 'crm-warehouses',
  imports: [FormsModule, MatButtonModule, CurrencyPipe, DecimalPipe],
  templateUrl: './warehouses.component.html',
  styleUrl: './warehouses.component.css'
})
export class WarehousesComponent implements OnInit {
  @Input({ required: true }) token = '';
  @Input() editable = true;
  private readonly http = inject(HttpClient);
  private readonly destroy = inject(DestroyRef);
  private directoryRead?: Subscription;
  private legacyRead?: Subscription;
  private stockRead?: Subscription;

  readonly directory = signal<Warehouse[]>([]);
  readonly legacyCodes = signal<string[]>([]);
  readonly stock = signal<WarehouseStock | null>(null);
  readonly directoryPage = signal(0);
  readonly directoryPages = signal(0);
  readonly legacyPage = signal(0);
  readonly legacyPages = signal(0);
  readonly stockPage = signal(0);
  readonly selected = signal<string | null>(null);
  readonly loading = signal(false);
  readonly legacyLoading = signal(false);
  readonly stockLoading = signal(false);
  readonly editor = signal<'add' | 'edit' | null>(null);
  readonly response = signal('');
  readonly failure = signal('');
  readonly writing = signal(false);
  status = 'all';
  draft: Warehouse = this.blank('');

  ngOnInit(): void {
    this.readDirectory(0);
    this.readLegacy(0);
  }

  readDirectory(page: number): void {
    this.directoryRead?.unsubscribe();
    this.loading.set(true);
    this.directoryRead = this.http.get<Page<Warehouse>>('/api/warehouses', this.query(page, { status: this.status }))
      .pipe(takeUntilDestroyed(this.destroy), finalize(() => this.loading.set(false)))
      .subscribe({
        next: data => { this.directory.set(data.content); this.directoryPage.set(page); this.directoryPages.set(data.totalPages); },
        error: () => this.failure.set('Could not load warehouse locations.')
      });
  }

  readLegacy(page: number): void {
    this.legacyRead?.unsubscribe();
    this.legacyLoading.set(true);
    this.legacyRead = this.http.get<Page<string>>('/api/warehouses/unregistered', this.query(page))
      .pipe(takeUntilDestroyed(this.destroy), finalize(() => this.legacyLoading.set(false)))
      .subscribe({
        next: data => { this.legacyCodes.set(data.content); this.legacyPage.set(page); this.legacyPages.set(data.totalPages); },
        error: () => this.failure.set('Could not load unregistered warehouse codes.')
      });
  }

  edit(row: Warehouse): void {
    if (this.writing()) return;
    this.failure.set('');
    this.response.set('');
    this.draft = { ...row };
    this.editor.set('edit');
  }

  create(code = ''): void {
    if (this.writing()) return;
    this.failure.set('');
    this.response.set('');
    this.draft = this.blank(code);
    this.editor.set('add');
  }

  save(): void {
    const mode = this.editor();
    if (!mode || this.writing() || !this.draft.code.trim() || !this.draft.name.trim() || !this.draft.location.trim()) return;
    this.writing.set(true);
    this.failure.set('');
    this.response.set('');
    const request = mode === 'edit'
      ? this.http.put<Warehouse>('/api/warehouses', this.draft, { headers: this.headers() })
      : this.http.post<Warehouse>('/api/warehouses', this.draft, { headers: this.headers() });
    request.pipe(takeUntilDestroyed(this.destroy), finalize(() => this.writing.set(false)))
      .subscribe({
        next: warehouse => {
          this.response.set(warehouse.name + ' saved.');
          this.editor.set(null);
          this.status = 'all';
          this.readDirectory(0);
          this.readLegacy(0);
          if (this.selected() === warehouse.code) this.inspect(warehouse.code);
        },
        error: error => this.failure.set(error.status === 409
          ? mode === 'add' ? 'That code is already registered.' : 'Warehouse changed since you opened it. Reload its details and try again.'
          : 'Could not save the warehouse. Check required details and your permission.')
      });
  }

  inspect(code: string, page = 0): void {
    this.stockRead?.unsubscribe();
    this.stockLoading.set(true);
    this.selected.set(code);
    this.failure.set('');
    this.stockRead = this.http.get<WarehouseStock>('/api/warehouses/balances', this.query(page, { code }))
      .pipe(takeUntilDestroyed(this.destroy), finalize(() => this.stockLoading.set(false)))
      .subscribe({
        next: data => { this.stock.set(data); this.stockPage.set(page); },
        error: () => { this.stock.set(null); this.failure.set('Could not load stock at ' + code + '.'); }
      });
  }

  closeStock(): void {
    this.stockRead?.unsubscribe();
    this.selected.set(null);
    this.stock.set(null);
  }

  private headers(): HttpHeaders { return new HttpHeaders({ Authorization: 'Bearer ' + this.token }); }
  private query(page: number, extra: Record<string, string> = {}) {
    return { headers: this.headers(), params: new HttpParams({ fromObject: { page, size: 25, ...extra } }) };
  }
  private blank(code: string): Warehouse {
    return { code, name: '', location: '', contactName: '', contactEmail: '', active: true, version: null };
  }
}
