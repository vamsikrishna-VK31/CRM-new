import {ChangeDetectionStrategy, Component, DestroyRef, effect, inject, input, signal, untracked} from '@angular/core';
import {HttpClient, HttpHeaders} from '@angular/common/http';
import {MatButtonModule} from '@angular/material/button';
import {takeUntilDestroyed} from '@angular/core/rxjs-interop';

type Alert = {
  key: string; type: 'LOW_STOCK' | 'OVERDUE_TASK' | 'OVERDUE_INVOICE' | 'TASK_DUE' | 'LEAD_FOLLOWUP' | 'NEW_CUSTOMER' | 'NEW_ORDER' | 'CUSTOM_WORKFLOW';
  severity: 'critical' | 'warning' | 'info'; title: string; detail: string;
  dueDate?: string; read: boolean;
};
type Inbox = {alerts: Alert[]; unreadInPreview: number; previewLimitPerSource: number};

@Component({
  selector: 'crm-notifications',
  standalone: true,
  imports: [MatButtonModule],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styles: [`
    .head,.alert{display:flex;align-items:flex-start;justify-content:space-between;gap:1rem}
    .head{margin-bottom:1rem}
    .head small,.alert p,.foot{color:var(--muted)}
    ul{list-style:none;display:grid;gap:.65rem;margin:0;padding:0}
    .alert{border:1px solid var(--line);border-radius:.8rem;padding:.75rem 1rem;background:var(--canvas)}
    .alert h3{font-size:.95rem;margin:.25rem 0;color:var(--ink)}
    .alert p{font-size:.85rem;overflow-wrap:anywhere}
    .alert button{flex:0 0 auto}
    .status-note,.foot{font-size:.8rem;margin-top:.8rem}
    .critical{color:var(--danger-text,#b91c1c);font-weight:700}
    .warning{color:var(--warning-text,#92400e);font-weight:700}
    :host-context(.dark) .critical{color:#fca5a5}
    :host-context(.dark) .warning{color:#fde68a}
    @media(max-width:600px){.alert{flex-direction:column;gap:.45rem}.alert button{align-self:flex-end}}
  `],
  template: `
    <section class="panel" aria-labelledby="notifications-title" [attr.aria-busy]="loading()">
      <div class="head">
        <div><h2 id="notifications-title">Needs attention</h2><small>{{inbox()?.unreadInPreview ?? 0}} unread in this view</small></div>
        <button mat-button type="button" (click)="load()" [disabled]="loading() || saving() !== ''">Refresh</button>
      </div>
      @if(error()){<p role="alert" class="error">{{error()}}</p>}
      <p class="status-note" role="status">@if(loading()){Refreshing alerts…} @else { {{status()}} }</p>
      @if(inbox();as current){
        @if(current.alerts.length){<ul>
          @for(item of current.alerts;track item.key){
            <li class="alert">
              <div>
                <small [class.critical]="item.severity==='critical'" [class.warning]="item.severity==='warning'">{{label[item.type]}}</small>
                <h3>{{item.title}}</h3>
                <p>{{item.detail}} @if(item.dueDate){ · Due {{item.dueDate}} }</p>
              </div>
              @if(!item.read&&editable()){
                <button mat-button type="button" [disabled]="saving() !== '' || loading()" (click)="markRead(item)"
                  [attr.aria-label]="'Mark read: '+item.title">Mark read</button>
              } @else {<small>{{item.read ? "Read" : "Unread"}}</small>}
            </li>
          }
        </ul>} @else {<p>No current stock, task, lead, order, customer, or invoice alerts.</p>}
        <p class="foot">Shows up to {{current.previewLimitPerSource}} active alerts per category. Read status is personal to your account. Reminders appear here only; no external messages are sent.</p>
      }
    </section>
  `
})
export class NotificationsComponent {
  readonly token=input.required<string>();
  readonly editable=input(true);
  readonly inbox=signal<Inbox | null>(null);
  readonly loading=signal(false);
  readonly error=signal('');
  readonly status=signal('');
  readonly saving=signal('');
  readonly label = {LOW_STOCK:'Inventory',OVERDUE_TASK:'Task',OVERDUE_INVOICE:'Invoice',TASK_DUE:'Task reminder',LEAD_FOLLOWUP:'Lead follow-up',NEW_CUSTOMER:'Customer',NEW_ORDER:'Sales pipeline',CUSTOM_WORKFLOW:'Custom workflow'};
  private readonly http=inject(HttpClient);
  private readonly destroyRef=inject(DestroyRef);

  constructor(){ effect(() => {if(this.token()) untracked(() => this.load());}); }
  private headers(){ return new HttpHeaders({Authorization:'Bearer '+this.token()}); }
  load(){
    this.loading.set(true);
    this.error.set('');
    this.http.get<Inbox>('/api/notifications',{headers:this.headers()}).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next:value=>{this.inbox.set(value);this.loading.set(false);},
      error:()=>{this.error.set('Unable to load the notification inbox. Try refreshing.');this.loading.set(false);}
    });
  }
  markRead(item:Alert){
    if(this.saving() || item.read) return;
    this.saving.set(item.key);this.status.set('');this.error.set('');
    this.http.put('/api/notifications/'+encodeURIComponent(item.key)+'/read',null,{headers:this.headers()})
      .pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next:()=>{
          this.saving.set('');
          this.inbox.update(inbox=>inbox ? {...inbox,unreadInPreview:Math.max(0,inbox.unreadInPreview-1),
            alerts:inbox.alerts.map(alert=>alert.key===item.key?{...alert,read:true}:alert)}:inbox);
          this.status.set('Notification marked read.');
        },
        error:e=>{
          this.saving.set('');
          this.error.set(e.status===404?'That alert has changed. Refresh the inbox.':'Unable to mark this alert read.');
        }
      });
  }
}
