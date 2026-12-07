import { HttpClient, HttpHeaders } from '@angular/common/http';
import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, DestroyRef, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { finalize } from 'rxjs';

type Trigger = 'TASK_DUE' | 'LEAD_FOLLOWUP' | 'NEW_CUSTOMER' | 'NEW_ORDER';
type Condition = 'ANY' | 'LINKED_TASK' | 'LEAD_STAGE' | 'MIN_RATING' | 'MIN_ORDER_TOTAL';
type Action = 'NOTIFY' | 'FLAG';
type Draft = {name:string; trigger:Trigger; condition:Condition; conditionValue:string | null;
  action:Action; advanceDays:number | null; enabled:boolean; revision?:number};
type Rule = Draft & {id:number; revision:number; changedAt:string; changedBy:string};
type Run = {id:number; revision:number; ruleName:string; trigger:Trigger; action:Action; subjectId:number; occurrence:string; recordedAt:string};
type History = {runs:Run[]; nextBefore:number | null};
const PATH='/api/notifications/rules/custom';
const TRIGGERS:Record<Trigger,string> = {
  TASK_DUE:'Task is due', LEAD_FOLLOWUP:'Lead follow-up is due', NEW_CUSTOMER:'Customer is added', NEW_ORDER:'Sales pipeline record is started'
};
const CONDITIONS:Record<Condition,string> = {
  ANY:'Always', LINKED_TASK:'Task is linked to a contact', LEAD_STAGE:'Lead is currently at a specific stage',
  MIN_RATING:'Customer rating is at least', MIN_ORDER_TOTAL:'Sales pipeline total is at least'
};
const EXTRA:Record<Trigger,Condition> = {
  TASK_DUE:'LINKED_TASK', LEAD_FOLLOWUP:'LEAD_STAGE', NEW_CUSTOMER:'MIN_RATING', NEW_ORDER:'MIN_ORDER_TOTAL'
};
const ACTIONS:Record<Action,string> = {NOTIFY:'Add an info notification', FLAG:'Flag for attention'};
const STAGES=[['NEW','New'],['CONTACTED','Contacted'],['QUALIFIED','Qualified'],['PROPOSAL_SENT','Proposal sent'],['NEGOTIATION','Negotiation']];
const initial = ():Draft => ({name:'',trigger:'TASK_DUE',condition:'ANY',conditionValue:null,action:'NOTIFY',advanceDays:0,enabled:false});

@Component({
  selector:'crm-custom-workflows',
  standalone:true,
  imports:[FormsModule,MatButtonModule,DatePipe],
  changeDetection:ChangeDetectionStrategy.OnPush,
  template: `
    <section class="panel builder" aria-labelledby="custom-workflows-title">
      <header class="top">
        <div><h2 id="custom-workflows-title">Workflow builder</h2>
          <p>Create a rule that watches for a CRM event and notifies the workspace inbox.</p>
        </div>
        <div class="buttons">
          <button mat-button type="button" (click)="load()" [disabled]="loading() || saving()">Reload</button>
          <button mat-flat-button type="button" (click)="open()" [disabled]="loading() || saving() || rules().length >= 50">Create workflow</button>
        </div>
      </header>
      @if(error()){<p class="error" role="alert">{{error()}}</p>}
      <p role="status">{{loading() ? 'Loading workflows…' : message()}}</p>
      @if(draft();as draft){
        <form (ngSubmit)="save(draft)" aria-labelledby="workflow-editor">
          <h3 id="workflow-editor">{{editing() === null ? 'New workflow' : 'Edit workflow'}}</h3>
          <fieldset [disabled]="saving()">
            <label>Rule name
              <input name="workflowName" maxlength="100" required placeholder="e.g. Follow up with qualified leads"
                [ngModel]="draft.name" (ngModelChange)="set({name:$event})">
            </label>
            <div class="steps">
              <label><span class="step">1 · When</span>
                <select name="trigger" [ngModel]="draft.trigger" (ngModelChange)="setTrigger($event)">
                  @for(type of triggers; track type){<option [value]="type">{{triggerLabel[type]}}</option>}
                </select>
              </label>
              <label><span class="step">2 · If</span>
                <select name="condition" [ngModel]="draft.condition" (ngModelChange)="set({condition:$event, conditionValue:null})">
                  <option value="ANY">Always</option>
                  <option [value]="extra[draft.trigger]">{{conditionLabel[extra[draft.trigger]]}}</option>
                </select>
              </label>
              <label><span class="step">3 · Then</span>
                <select name="action" [ngModel]="draft.action" (ngModelChange)="set({action:$event})">
                  <option value="NOTIFY">{{actionLabel.NOTIFY}}</option><option value="FLAG">{{actionLabel.FLAG}}</option>
                </select>
              </label>
            </div>
            @if(draft.condition === 'LEAD_STAGE'){
              <label>Lead stage
                <select name="conditionValue" required [ngModel]="draft.conditionValue" (ngModelChange)="set({conditionValue:$event})">
                  <option [ngValue]="null" disabled>Choose a stage</option>
                  @for(stage of stages; track stage[0]){<option [value]="stage[0]">{{stage[1]}}</option>}
                </select>
              </label>
            } @else if(draft.condition === 'MIN_RATING'){
              <label>Minimum rating
                <select name="conditionValue" required [ngModel]="draft.conditionValue" (ngModelChange)="set({conditionValue:$event})">
                  <option [ngValue]="null" disabled>Choose a rating</option>
                  @for(rating of ['1','2','3','4','5']; track rating){<option [value]="rating">{{rating}}</option>}
                </select>
              </label>
            } @else if(draft.condition === 'MIN_ORDER_TOTAL'){
              <label>Minimum total (₹)
                <input name="conditionValue" inputmode="decimal" maxlength="16" required [ngModel]="draft.conditionValue" (ngModelChange)="set({conditionValue:$event})">
              </label>
            }
            @if(isDated(draft.trigger)){
              <label>Days early (0–14)
                <input name="advanceDays" type="number" min="0" max="14" step="1" required
                  [ngModel]="draft.advanceDays" (ngModelChange)="set({advanceDays:$event})">
              </label>
            }
            <label class="checkbox"><input name="enabled" type="checkbox" [ngModel]="draft.enabled" (ngModelChange)="set({enabled:$event})"> Enable this rule</label>
            <div class="buttons">
              <button mat-flat-button type="submit" [disabled]="!valid(draft) || saving()">{{saving() ? 'Saving…' : 'Save workflow'}}</button>
              <button mat-button type="button" (click)="close()">Cancel</button>
            </div>
          </fieldset>
        </form>
      }
      @if(!loading() && rules().length === 0){<p>No custom workflows. Built-in reminders still have their own settings.</p>}
      <ul>
        @for(rule of rules();track rule.id){
          <li class="rule">
            <div><h3>{{rule.name}} <span class="state" [class.live]="rule.enabled">{{rule.enabled ? 'Enabled' : 'Paused'}}</span></h3>
              <p>{{triggerLabel[rule.trigger]}} · {{conditionSummary(rule)}} · {{actionLabel[rule.action]}}
                @if(rule.advanceDays){ · {{rule.advanceDays}} days early}</p>
              <small>Revision {{rule.revision + 1}} · Updated by {{rule.changedBy}}</small>
            </div>
            <div class="buttons">
              <button mat-button type="button" (click)="open(rule)" [disabled]="saving() || loading()" [attr.aria-label]="'Edit workflow '+rule.name">Edit</button>
              <button mat-button type="button" (click)="viewHistory(rule)" [disabled]="historyLoading()"
                [attr.aria-expanded]="historyRule()?.id === rule.id" [attr.aria-label]="'Run history for '+rule.name">Run history</button>
            </div>
          </li>
        }
      </ul>
      @if(historyRule(); as selected){
        <section class="history" aria-label="Workflow run history">
          <h3>Run history · {{selected.name}}</h3>
          @if(historyError()){<p role="alert">{{historyError()}}</p>}
          @if(historyLoading()){<p role="status">Loading run history…</p>}
          @if(!historyLoading() && !historyError() && runs().length === 0){<p>No runs recorded yet.</p>}
          <ol>
            @for(run of runs();track run.id){
              <li><strong>{{run.ruleName}}</strong> · {{triggerLabel[run.trigger]}} (#{{run.subjectId}})
                · {{actionLabel[run.action]}} · Revision {{run.revision + 1}} · {{run.recordedAt | date:'medium':'+0530'}} IST</li>
            }
          </ol>
          @if(nextBefore()){<button mat-button type="button" (click)="loadHistory()" [disabled]="historyLoading()">Load earlier runs</button>}
          <button mat-button type="button" (click)="historyRule.set(null)" [disabled]="historyLoading()">Close history</button>
        </section>
      }
      <p class="help">Rules use current record details when the scheduler runs. New-record rules do not backfill older records.
        Dated rules can act on open records due on or after the day this revision was saved. Pausing stops new runs but keeps history.
        Custom alerts appear in the shared inbox only. There are no external messages or changes to business records.</p>
    </section>
  `,
  styles:[`
    .builder{margin-top:1rem;overflow-wrap:anywhere}
    .top,.rule{display:flex;align-items:start;justify-content:space-between;gap:.7rem;flex-wrap:wrap}
    .buttons{display:flex;gap:.35rem;flex-wrap:wrap;align-items:center}
    h3{font-size:.95rem;margin:.2rem 0}
    p,small{font-size:.83rem;color:var(--muted);margin:.3rem 0}
    fieldset{display:grid;gap:.65rem;border:0;padding:0;min-inline-size:0}
    form,.history{background:var(--canvas);border:1px solid var(--line);border-radius:.8rem;padding:.9rem;margin:.6rem 0}
    .steps{display:grid;grid-template-columns:repeat(auto-fit,minmax(min(100%,12rem),1fr));gap:.65rem}
    label{display:grid;gap:.3rem;min-width:0;font-size:.85rem;font-weight:650}
    label.checkbox{display:flex;align-items:center;font-weight:500}
    input:not([type=checkbox]),select{color:var(--ink);background:var(--surface);border:1px solid var(--line);
      border-radius:.45rem;padding:.45rem;max-width:100%;min-height:2.4rem;width:100%;font:inherit;font-weight:400}
    .step{color:var(--muted)}
    ul,ol{list-style:none;padding:0;margin:0}
    .rule,.history li{border-bottom:1px solid var(--line);padding:.6rem 0}
    .history li{font-size:.85rem}
    .state{display:inline-block;padding:.15rem .45rem;margin-left:.3rem;border-radius:.4rem;background:var(--canvas);font-weight:600;font-size:.72rem}
    .live{background:var(--accent-soft);color:var(--ink)}
    .help{margin-top:.8rem}
  `]
})
export class CustomWorkflowsComponent {
  readonly token=input.required<string>();
  readonly rules=signal<Rule[]>([]);
  readonly draft=signal<Draft | null>(null);
  readonly editing=signal<number | null>(null);
  readonly loading=signal(false);
  readonly saving=signal(false);
  readonly message=signal('');
  readonly error=signal('');
  readonly historyRule=signal<Rule | null>(null);
  readonly historyLoading=signal(false);
  readonly historyError=signal('');
  readonly runs=signal<Run[]>([]);
  readonly nextBefore=signal<number | null>(null);
  readonly triggers=Object.keys(TRIGGERS) as Trigger[];
  readonly triggerLabel=TRIGGERS;
  readonly extra=EXTRA;
  readonly conditionLabel=CONDITIONS;
  readonly actionLabel=ACTIONS;
  readonly stages=STAGES;

  private readonly http=inject(HttpClient);
  private readonly destroy=inject(DestroyRef);

  constructor(){ effect(() => {if(this.token()) untracked(() => this.load());}); }
  private headers(){return new HttpHeaders({Authorization:'Bearer '+this.token()});}
  isDated(trigger:Trigger){return trigger==='TASK_DUE' || trigger==='LEAD_FOLLOWUP';}
  load(){
    if(this.loading() || this.saving()) return;
    this.loading.set(true);this.error.set('');this.message.set('');
    this.http.get<Rule[]>(PATH,{headers:this.headers()})
      .pipe(takeUntilDestroyed(this.destroy),finalize(()=>this.loading.set(false)))
      .subscribe({next:rules=>this.rules.set(rules),error:()=>this.error.set('Unable to load custom workflows.')});
  }
  open(rule?:Rule){
    this.editing.set(rule?.id ?? null);
    if(!rule){this.draft.set(initial());return;}
    const {name,trigger,condition,conditionValue,action,advanceDays,enabled,revision}=rule;
    this.draft.set({name,trigger,condition,conditionValue,action,advanceDays,enabled,revision});
  }
  close(){this.draft.set(null);this.editing.set(null);}
  set(change:Partial<Draft>){this.draft.update(d=>d ? {...d,...change} : null);}
  setTrigger(trigger:Trigger){this.set({trigger,condition:'ANY',conditionValue:null,advanceDays:0});}
  valid(d:Draft){
    if(!d.name.trim() || d.advanceDays===null || !Number.isInteger(d.advanceDays) || d.advanceDays<0 || d.advanceDays>14) return false;
    if(d.condition==='LEAD_STAGE' || d.condition==='MIN_RATING') return !!d.conditionValue;
    return d.condition!=='MIN_ORDER_TOTAL' || (!!d.conditionValue && /^(0|[1-9][0-9]{0,12})([.][0-9]{1,2})?$/.test(d.conditionValue) && Number(d.conditionValue)>0);
  }
  conditionSummary(rule:Rule){
    if(!rule.conditionValue) return CONDITIONS[rule.condition];
    const value=rule.condition==='LEAD_STAGE' ? (STAGES.find(stage=>stage[0]===rule.conditionValue)?.[1] ?? rule.conditionValue)
      : (rule.condition==='MIN_ORDER_TOTAL' ? '₹'+rule.conditionValue : rule.conditionValue);
    return CONDITIONS[rule.condition]+' '+value;
  }
  save(d:Draft){
    if(this.saving() || !this.valid(d)) return;
    const id=this.editing();const opts={headers:this.headers()};
    this.saving.set(true);this.error.set('');this.message.set('');
    const request=id===null ? this.http.post<Rule>(PATH,d,opts) : this.http.put<Rule>(PATH+'/'+id,d,opts);
    request.pipe(takeUntilDestroyed(this.destroy),finalize(()=>this.saving.set(false))).subscribe({
      next:rule=>{
        this.rules.update(rules=>id===null ? [...rules,rule] : rules.map(item=>item.id===rule.id ? rule : item));
        this.close();
        this.message.set(rule.enabled ? 'Workflow saved and enabled.' : 'Workflow saved and paused.');
      },
      error:e=>this.error.set(e.status===409
        ? 'Could not save. Reload rules, then reopen the latest version. A workspace can store up to 50 rules.'
        : 'Unable to save the workflow. Check its condition and try again.')
    });
  }
  viewHistory(rule:Rule){
    if(this.historyRule()?.id===rule.id){this.historyRule.set(null);return;}
    this.historyRule.set(rule);this.runs.set([]);this.nextBefore.set(null);this.loadHistory();
  }
  loadHistory(){
    const rule=this.historyRule();if(!rule || this.historyLoading())return;
    const before=this.nextBefore();
    const path=PATH+'/'+rule.id+'/runs'+(before===null ? '' : '?before='+before);
    this.historyLoading.set(true);this.historyError.set('');
    this.http.get<History>(path,{headers:this.headers()})
      .pipe(takeUntilDestroyed(this.destroy),finalize(()=>this.historyLoading.set(false)))
      .subscribe({next:h=>{this.runs.update(r=>[...r,...h.runs]);this.nextBefore.set(h.nextBefore);},
        error:()=>this.historyError.set('Unable to read the run history.')});
  }
}
