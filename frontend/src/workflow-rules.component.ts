import { HttpClient, HttpHeaders } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, DestroyRef, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { finalize } from 'rxjs';
import { CustomWorkflowsComponent } from './custom-workflows.component';

type RuleType = 'TASK_DUE' | 'LEAD_FOLLOWUP' | 'NEW_CUSTOMER' | 'NEW_ORDER';
type Rule = { type: RuleType; enabled: boolean; advanceDays: number; revision: number; changedBy: string | null; changedAt: string | null };
type Draft = { enabled: boolean; advanceDays: number | null };
const PATH = '/api/notifications/rules';
const LABEL: Record<RuleType, string> = {
  TASK_DUE: 'Task reminders', LEAD_FOLLOWUP: 'Lead follow-ups', NEW_CUSTOMER: 'New customers', NEW_ORDER: 'New sales pipeline records',
};

@Component({
  selector: 'crm-workflow-rules',
  standalone: true,
  imports: [FormsModule, MatButtonModule, CustomWorkflowsComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <section class="panel rules" aria-labelledby="workflow-rules-title" [attr.aria-busy]="loading()">
      <header>
        <div><h2 id="workflow-rules-title">Built-in workflow rules</h2>
          <p>Set which reminders run and when. Settings apply to this workspace, not just your account.</p>
        </div>
        <button mat-button type="button" (click)="load()" [disabled]="loading() || saving() !== null">Reload rules</button>
      </header>
      @if(error()){ <p class="error" role="alert">{{error()}}</p> }
      @if(status()){ <p role="status">{{status()}}</p> }
      @if(loading()){ <p role="status">Loading workflow rules…</p> }
      @for (row of rows(); track row.type) {
        @if(drafts()[row.type]; as draft){
          <form (ngSubmit)="save(row, draft)" [attr.aria-label]="label[row.type]">
            <div>
              <h3>{{label[row.type]}}</h3>
              <small>{{row.changedBy ? 'Last changed by ' + row.changedBy : 'Workspace default'}}</small>
            </div>
            <label class="enabled"><input type="checkbox" name="enabled" [ngModel]="draft.enabled"
              (ngModelChange)="edit(row.type, {enabled: $event})" [disabled]="saving() !== null || loading()"> Enabled</label>
            @if(canAdvance(row.type)){
              <label>Days early
                <input type="number" name="advanceDays" min="0" max="14" step="1" required
                  [ngModel]="draft.advanceDays" (ngModelChange)="edit(row.type, {advanceDays: $event})"
                  [disabled]="saving() !== null || loading()">
              </label>
            }
            <button mat-button type="submit" [disabled]="loading() || saving() !== null || !valid(draft) || unchanged(row,draft)"
              [attr.aria-label]="'Save ' + label[row.type]">{{saving() === row.type ? 'Saving…' : 'Save'}}</button>
          </form>
        }
      }
      <p class="help">0 days means on the due date. Changes apply to the next reminder scan. Stock, overdue task and overdue invoice alerts stay on. No external messages are sent.</p>
    </section>
    <crm-custom-workflows [token]="token()"/>
  `,
  styles: [`
    .rules{margin-top:1rem}
    header{display:flex;justify-content:space-between;align-items:start;gap:.6rem}
    p, small{font-size:.8rem;color:var(--muted)}
    p{margin:.35rem 0 .6rem}
    h3{font-size:.9rem;margin:0}
    form{display:flex;align-items:center;flex-wrap:wrap;gap:.7rem;padding:.7rem 0;border-bottom:1px solid var(--line)}
    form>div{flex:1 1 12rem}
    label{display:flex;align-items:center;gap:.4rem;font-size:.82rem}
    input[type=number]{width:4.1rem;padding:.35rem;border:1px solid var(--line);border-radius:.45rem;background:var(--surface)}
    .help{margin-top:.8rem}
  `]
})
export class WorkflowRulesComponent {
  readonly token = input.required<string>();
  readonly loading = signal(false);
  readonly saving = signal<RuleType | null>(null);
  readonly rows = signal<Rule[]>([]);
  readonly drafts = signal<Partial<Record<RuleType, Draft>>>({});
  readonly error = signal('');
  readonly status = signal('');
  readonly label = LABEL;
  private readonly http = inject(HttpClient);
  private readonly destroy = inject(DestroyRef);

  constructor() { effect(() => { if (this.token()) untracked(() => this.load()); }); }
  private headers() { return new HttpHeaders({ Authorization: 'Bearer ' + this.token() }); }
  canAdvance(type: RuleType) { return type === 'TASK_DUE' || type === 'LEAD_FOLLOWUP'; }
  valid(draft: Draft) { return draft.advanceDays !== null && Number.isInteger(draft.advanceDays) && draft.advanceDays >= 0 && draft.advanceDays <= 14; }
  unchanged(row: Rule, draft: Draft) { return draft.enabled === row.enabled && draft.advanceDays === row.advanceDays; }
  edit(type: RuleType, change: Partial<Draft>) {
    this.drafts.update(all => {
      const current = all[type];
      return current ? { ...all, [type]: { ...current, ...change } } : all;
    });
  }
  load() {
    if (this.loading() || this.saving()) return;
    this.loading.set(true); this.error.set(''); this.status.set('');
    this.http.get<Rule[]>(PATH, { headers: this.headers() })
      .pipe(takeUntilDestroyed(this.destroy), finalize(() => this.loading.set(false)))
      .subscribe({
        next: rows => {
          this.rows.set(rows);
          this.drafts.set(Object.fromEntries(rows.map(row => [row.type, { enabled: row.enabled, advanceDays: row.advanceDays }])));
        },
        error: () => this.error.set('Unable to load workflow rules.')
      });
  }
  save(row: Rule, draft: Draft) {
    if (this.loading() || this.saving() || !this.valid(draft) || this.unchanged(row, draft)) return;
    this.saving.set(row.type); this.error.set(''); this.status.set('');
    this.http.put<Rule>(PATH + '/' + row.type, { ...draft, revision: row.revision }, { headers: this.headers() })
      .pipe(takeUntilDestroyed(this.destroy), finalize(() => this.saving.set(null)))
      .subscribe({
        next: saved => {
          this.rows.update(rows => rows.map(existing => existing.type === saved.type ? saved : existing));
          this.edit(saved.type, { enabled: saved.enabled, advanceDays: saved.advanceDays });
          this.status.set(LABEL[saved.type] + ' updated.');
        },
        error: error => this.error.set(error.status === 409 ?
          'This rule changed elsewhere. Reload rules before editing it again.' : 'Unable to save this rule.')
      });
  }
}
