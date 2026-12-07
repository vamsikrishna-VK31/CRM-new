import {CurrencyPipe, DatePipe, DecimalPipe} from '@angular/common';
import {HttpClient, HttpHeaders, HttpParams} from '@angular/common/http';
import {ChangeDetectionStrategy, Component, inject, Input, OnChanges, OnDestroy, OnInit, SimpleChanges, signal} from '@angular/core';
import {FormsModule} from '@angular/forms';
import {MatButtonModule} from '@angular/material/button';
import {finalize, Subscription} from 'rxjs';

type Format = 'csv' | 'xlsx' | 'pdf';
type Kind = 'sales' | 'invoices' | 'inventory' | 'profit' | 'customers' | 'payments' | 'cash-receipts' | 'expenses' | 'employees';
type ReportColumn = { label: string; type: string };
type ReportView = {
  name: string; note: string; columns: ReportColumn[]; rows: (string | number | boolean | null)[][];
  page: number; size: number; hasNext: boolean; from: string | null; to: string | null;
  cashSummary?: {receiptCount:number; cashReceived:number};
};

@Component({
  selector: 'crm-reports',
  imports: [FormsModule, MatButtonModule, CurrencyPipe, DatePipe, DecimalPipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styles: [`
    .report-options { display:flex; flex-wrap:wrap; gap:1rem; align-items:end; padding:0 0 1rem; }
    .report-options label { min-width: 10rem; flex: 1 1 10rem; }
    .report-description { margin:.25rem 0 1rem; }
    .report-actions { display:flex; flex-wrap:wrap; gap:.5rem; }
    .report-period { font-variant-numeric:tabular-nums; }
    .cash-summary { display:flex; flex-wrap:wrap; gap:1rem 2rem; padding:.5rem 0 1rem; }
    .cash-summary p { margin:0; }
    .report-numeric { text-align:right; font-variant-numeric:tabular-nums; white-space:nowrap; }
    .report-caption { position:absolute; width:1px; height:1px; overflow:hidden; clip-path:inset(50%); }
    @media(max-width:560px) { .report-options button { width:100%; } }
  `],
  template: `
    <article class="panel">
      <div class="table-toolbar">
        <div><h2>Report center</h2><p class="report-description">Review business records or download the selected report.</p></div>
      </div>
      <form class="report-options" (ngSubmit)="apply()">
        <label>Report<select name="report" aria-label="Report type" [ngModel]="kind()" (ngModelChange)="choose($event)">
          @for(item of options(); track item.kind){<option [value]="item.kind">{{item.label}}</option>}
        </select></label>
        @if(showDates()){
          <label>From (IST)<input type="date" name="from" [(ngModel)]="from"></label>
          <label>Through (IST)<input type="date" name="to" [(ngModel)]="to"></label>
        }
        <button type="submit" mat-flat-button [disabled]="loading()">Run report</button>
      </form>
      @if(error()){<p class="error" role="alert">{{error()}}</p>}
      @if(loading()){<p role="status">Loading report…</p>}
      @if(view(); as report){
        <div class="table-toolbar">
          <div>
            <h2>{{report.name}}</h2>
            <p class="report-description">{{report.note}}</p>
            @if(report.from && report.to){<p class="report-period">{{report.from}} to {{report.to}} (IST)</p>}
          </div>
          <div class="report-actions" aria-label="Download report">
            @for(f of formats; track f){
              <button type="button" mat-stroked-button [disabled]="loading() || downloading() || !report.rows.length"
                (click)="download(f)" [attr.aria-label]="'Download ' + report.name + ' as ' + f.toUpperCase()">{{f.toUpperCase()}}</button>
            }
          </div>
        </div>
        @if(report.cashSummary; as summary) {
          <div class="cash-summary" role="group" aria-label="Totals for the selected period">
            <p><strong>Cash received:</strong> {{summary.cashReceived | currency:'INR':'symbol':'1.2-2'}}</p>
            <p><strong>Receipts:</strong> {{summary.receiptCount | number}}</p>
          </div>
        }
        @if(exportNotice()){<p role="status">{{exportNotice()}}</p>}
        @if(report.rows.length){
          <div class="table-scroll" tabindex="0" [attr.aria-label]="report.name + ' table, scroll horizontally if needed'">
            <table>
              <caption class="report-caption">{{report.name}} results</caption>
              <thead><tr>@for(col of report.columns; track col.label){<th scope="col" [class.report-numeric]="numeric(col)">{{col.label}}</th>}</tr></thead>
              <tbody>
                @for(row of report.rows; track $index){
                  <tr>@for(col of report.columns; track col.label; let i=$index){
                    <td [class.report-numeric]="numeric(col)">
                      @if(row[i] == null){<span aria-label="Not available">—</span>}
                      @else if(col.type === 'currency'){ {{asNumeric(row[i]) | currency:'INR':'symbol':'1.2-2'}} }
                      @else if(col.type === 'number'){ {{asNumeric(row[i]) | number}} }
                      @else if(col.type === 'percent'){ {{asNumeric(row[i]) | number:'1.0-2'}}% }
                      @else if(col.type === 'instant'){ {{asText(row[i]) | date:'dd MMM yyyy, HH:mm:ss':'+0530'}} }
                      @else if(row[i] === true){ Yes }
                      @else if(row[i] === false){ No }
                      @else { {{row[i]}} }
                    </td>
                  }</tr>
                }
              </tbody>
            </table>
          </div>
        } @else { <div class="empty">No records match this report.</div> }
        <nav class="pager" aria-label="Report pages">
          <button type="button" mat-button [disabled]="report.page === 0 || loading()" (click)="load(report.page - 1)">Previous</button>
          <span aria-live="polite">Page {{report.page + 1}}</span>
          <button type="button" mat-button [disabled]="!report.hasNext || loading()" (click)="load(report.page + 1)">Next</button>
        </nav>
      }
    </article>
  `,
})
export class ReportsComponent implements OnInit, OnChanges, OnDestroy {
  @Input({required: true}) token = '';
  @Input() includeEmployees = false;
  @Input() visibleKinds: ReadonlySet<string> | null = null;
  private http = inject(HttpClient);
  private read?: Subscription;
  private exports = new Subscription();
  private filter = {from:'',to:''};

  readonly kind = signal<Kind>('sales');
  readonly view = signal<ReportView | null>(null);
  readonly loading = signal(false);
  readonly downloading = signal(false);
  readonly error = signal('');
  readonly exportNotice = signal('');
  readonly formats: Format[] = ['csv','xlsx','pdf'];
  private readonly baseOptions: {kind: Kind; label: string}[] = [
    {kind:'sales',label:'Sales'}, {kind:'invoices',label:'Invoices'}, {kind:'inventory',label:'Inventory'},
    {kind:'profit',label:'Product profitability'}, {kind:'customers',label:'Customers'},
    {kind:'payments',label:'Payments'}, {kind:'cash-receipts',label:'Cash receipts'}, {kind:'expenses',label:'Expenses'},
  ];
  options(): {kind: Kind; label: string}[] {
    const options = this.includeEmployees
      ? [...this.baseOptions,{kind:'employees' as const,label:'Employee attendance'}]
      : this.baseOptions;
    return options.filter(option => this.visibleKinds === null || this.visibleKinds.has(option.kind));
  }
  from = '';
  to = '';

  ngOnInit() { this.syncKind(); this.apply(); }
  ngOnChanges(changes: SimpleChanges) {
    if (changes['visibleKinds'] && !changes['visibleKinds'].firstChange && this.syncKind()) this.apply();
  }
  private syncKind() {
    const options = this.options();
    if (!options.length || options.some(option => option.kind === this.kind())) return false;
    this.kind.set(options[0].kind);
    return true;
  }
  ngOnDestroy() { this.read?.unsubscribe(); this.exports.unsubscribe(); }
  showDates() { return this.kind() !== 'inventory' && this.kind() !== 'customers'; }
  private headers() { return new HttpHeaders({Authorization: 'Bearer ' + this.token}); }
  private params() {
    let p = new HttpParams();
    if(this.showDates() && this.filter.from) p = p.set('from',this.filter.from);
    if(this.showDates() && this.filter.to) p = p.set('to',this.filter.to);
    return p;
  }
  choose(kind: Kind) {
    this.kind.set(kind);
    this.apply();
  }
  apply() {
    this.filter = {from:this.from,to:this.to};
    this.view.set(null);
    if (this.options().some(option => option.kind === this.kind())) this.load(0);
  }
  load(page: number) {
    this.read?.unsubscribe();
    this.loading.set(true);
    this.error.set('');
    this.exportNotice.set('');
    this.read = this.http.get<ReportView>('/api/reports/' + this.kind(),{
      headers:this.headers(),params:this.params().set('page',page).set('size',25),
    }).pipe(finalize(()=>this.loading.set(false))).subscribe({
      next:r=>this.view.set(r),
      error:e=>this.error.set(e.status===400?'Choose a valid date range of 366 days or fewer.':'Unable to load the report.'),
    });
  }
  download(format: Format) {
    if(this.downloading() || !this.view()?.rows.length) return;
    const kind=this.kind();
    this.downloading.set(true);
    this.exportNotice.set('Preparing download…');
    this.exports.add(this.http.get('/api/reports/' + kind + '/export',{
      headers:this.headers(),params:this.params().set('format',format),responseType:'blob',
    }).pipe(finalize(()=>this.downloading.set(false))).subscribe({
      next:blob=>{
        const url=URL.createObjectURL(blob), anchor=document.createElement('a');
        anchor.href=url; anchor.download='crm-new-'+kind+'.'+format;
        anchor.click(); setTimeout(()=>URL.revokeObjectURL(url),1000);
        this.exportNotice.set('Download ready.');
      },
      error:e=>this.exportNotice.set(e.status===413
        ? 'Export exceeds 2,000 rows. Use a shorter date range for dated reports.'
        : 'Unable to export this report.'),
    }));
  }
  numeric(c:ReportColumn) { return c.type==='currency' || c.type==='percent' || c.type==='number'; }
  asNumeric(v: string|number|boolean|null) { return typeof v==='number' ? v : null; }
  asText(v: string|number|boolean|null) { return typeof v==='string' ? v : null; }
}
