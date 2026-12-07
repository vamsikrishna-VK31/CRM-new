import {HttpClient, HttpHeaders, HttpParams} from '@angular/common/http';
import {ChangeDetectionStrategy, Component, Input, OnDestroy, OnInit, inject, signal} from '@angular/core';
import {FormsModule} from '@angular/forms';
import {MatButtonModule} from '@angular/material/button';
import {Subscription, finalize} from 'rxjs';

type TaskState = 'OPEN' | 'COMPLETED' | 'OVERDUE' | 'ALL';
type Task = {
  id:number; version:number; title:string; notes:string|null; contactName:string|null;
  dueDate:string; state:'OPEN'|'COMPLETED'; overdue:boolean; createdBy:string;
};
type TaskPage = {rows:Task[]; page:number; size:number; hasNext:boolean};
type ContactChoice = {id:number; name:string; company:string|null};
type ContactKind = '' | 'leads' | 'customers';

@Component({
  selector:'crm-tasks',
  changeDetection:ChangeDetectionStrategy.OnPush,
  imports:[FormsModule,MatButtonModule],
  styles:[`
   .task-header{gap:1rem;flex-wrap:wrap}
   .task-state{min-width:9rem}
   .task-form{margin-bottom:1rem}
   .task-title{font-weight:650}
   .task-notes{font-size:.85rem;color:var(--muted,#64748b);white-space:pre-line;overflow-wrap:anywhere;max-width:32rem}
   .task-overdue{font-weight:700;border:1px solid currentColor;color:var(--danger-text,#be123c);padding:.15rem .45rem;border-radius:1rem}
   .task-status{white-space:nowrap}
   .task-list-table{margin:0;table-layout:auto}
   .task-list-table caption{position:absolute;width:1px;height:1px;clip-path:inset(50%);overflow:hidden}
   @media(max-width:560px){.task-state{width:100%}.task-state select{max-width:none}}
  `],
  template:`
   @if(editable&&editing()){
    <article class="panel task-form"><h2 id="task-form-title">Create a follow-up task</h2>
     <form (ngSubmit)="create()" aria-labelledby="task-form-title">
      <div class="fields">
       <label>Task title<input name="title" maxlength="180" [(ngModel)]="title" required></label>
       <label>Due date (IST)<input name="dueDate" type="date" [(ngModel)]="dueDate" required></label>
       <label>Link to a contact (optional)<select name="contactKind" [ngModel]="contactKind()" (ngModelChange)="chooseKind($event)">
        <option value="">Do not link</option><option value="leads">Lead</option><option value="customers">Customer</option>
       </select></label>
       @if(contactKind()){
        <label>Recent contact<select name="contactId" [(ngModel)]="contactId" [disabled]="readingContacts()" required>
         <option [ngValue]="null">Select a contact</option>
         @for(c of choices();track c.id){<option [ngValue]="c.id">{{c.name}}{{c.company ? ' · '+c.company : ''}}</option>}
        </select></label>
       }
      </div>
      @if(readingContacts()){<p role="status">Loading contacts…</p>}
      @if(contactIssue()){<p class="error" role="alert">{{contactIssue()}}</p>}
      <label>Notes<textarea name="notes" [(ngModel)]="notes" maxlength="2000" rows="3"></textarea></label>
      <p>Tasks are tracked here. No email or SMS reminder is sent.</p>
      @if(createError()){<p class="error" role="alert">{{createError()}}</p>}
      <div class="form-actions">
       <button type="button" mat-button [disabled]="saving()" (click)="editing.set(false)">Cancel</button>
       <button type="submit" mat-flat-button [disabled]="saving() || readingContacts()">Save task</button>
      </div>
     </form></article>
   }
   <article class="panel">
    <div class="table-toolbar task-header">
     <div><h2>Follow-up tasks</h2><p>Manage due dates and mark work done.</p></div>
     <label class="task-state">Task filter<select name="filter" [ngModel]="filter()" (ngModelChange)="changeFilter($event)">
      <option value="OPEN">Open</option><option value="OVERDUE">Overdue</option><option value="COMPLETED">Completed</option><option value="ALL">All tasks</option>
     </select></label>
     @if(editable){<button type="button" mat-flat-button [disabled]="editing()" (click)="open()">Add task</button>}
    </div>
    @if(notice()){<p role="status">{{notice()}}</p>}
    @if(error()){<p class="error" role="alert">{{error()}}</p>}
    @if(loading()){<p role="status">Loading tasks…</p>}
    @else if(tasks().length){
     <div class="table-scroll" tabindex="0" aria-label="Tasks data grid">
      <table class="task-list-table"><caption>Follow-up tasks</caption><thead><tr><th scope="col">Task</th><th scope="col">Contact</th><th scope="col">Due date</th><th scope="col">Status</th><th scope="col">Action</th></tr></thead>
       <tbody>@for(task of tasks();track task.id){
        <tr>
         <td><div class="task-title">{{task.title}}</div>@if(task.notes){<p class="task-notes">{{task.notes}}</p>}</td>
         <td>{{task.contactName || '—'}}</td><td>{{task.dueDate}}</td>
         <td class="task-status">@if(task.overdue){<span class="task-overdue">Overdue</span>}@else{ {{task.state === 'OPEN' ? 'Open' : 'Completed'}} }</td>
         <td>@if(editable){<button type="button" mat-button [disabled]="changing() !== null" (click)="toggle(task)"
          [attr.aria-label]="(task.state === 'OPEN' ? 'Complete ' : 'Reopen ') + task.title">{{task.state === 'OPEN' ? 'Complete' : 'Reopen'}}</button>}</td>
        </tr>
       }</tbody>
      </table>
     </div>
    } @else { <div class="empty">No tasks match this filter.</div> }
    <nav class="pager" aria-label="Task pages">
     <button type="button" mat-button [disabled]="page() === 0 || loading()" (click)="load(page()-1)">Previous</button>
     <span>Page {{page()+1}}</span>
     <button type="button" mat-button [disabled]="!hasNext() || loading()" (click)="load(page()+1)">Next</button>
    </nav>
   </article>
  `,
})
export class TasksComponent implements OnInit,OnDestroy {
  @Input({required:true}) token='';
  @Input() editable = true;
  private http=inject(HttpClient);
  private read?:Subscription;
  private contactRead?:Subscription;
  private writes=new Subscription();
  readonly loading=signal(false);
  readonly saving=signal(false);
  readonly changing=signal<number|null>(null);
  readonly readingContacts=signal(false);
  readonly editing=signal(false);
  readonly error=signal('');
  readonly createError=signal('');
  readonly contactIssue=signal('');
  readonly notice=signal('');
  readonly tasks=signal<Task[]>([]);
  readonly choices=signal<ContactChoice[]>([]);
  readonly filter=signal<TaskState>('OPEN');
  readonly contactKind=signal<ContactKind>('');
  readonly page=signal(0);
  readonly hasNext=signal(false);
  title='';
  dueDate='';
  notes='';
  contactId:number|null=null;
  private headers(){return new HttpHeaders({Authorization:'Bearer '+this.token});}

  ngOnInit(){this.load(0);}
  ngOnDestroy(){this.read?.unsubscribe();this.contactRead?.unsubscribe();this.writes.unsubscribe();}
  changeFilter(state:TaskState){this.filter.set(state);this.notice.set('');this.load(0);}
  load(page:number){
    this.read?.unsubscribe(); this.loading.set(true); this.error.set('');
    const params=new HttpParams().set('state',this.filter()).set('page',page).set('size',25);
    this.read=this.http.get<TaskPage>('/api/tasks',{headers:this.headers(),params}).pipe(finalize(()=>this.loading.set(false))).subscribe({
      next:r=>{
        if(!r.rows.length && page>0){ queueMicrotask(()=>this.load(page-1));return; }
        this.tasks.set(r.rows);this.page.set(r.page);this.hasNext.set(r.hasNext);
      },
      error:()=>{this.tasks.set([]);this.hasNext.set(false);this.error.set('Unable to load tasks.');},
    });
  }

  open(){
    this.title='';this.notes='';this.dueDate='';this.createError.set('');
    this.chooseKind('');this.editing.set(true);
  }
  chooseKind(kind:ContactKind){
    this.contactRead?.unsubscribe();this.contactKind.set(kind);this.contactId=null;
    this.choices.set([]);this.contactIssue.set('');
    if(!kind)return;
    this.readingContacts.set(true);
    const params=new HttpParams().set('page',0).set('size',100);
    this.contactRead=this.http.get<{content:ContactChoice[]}>('/api/'+kind,{headers:this.headers(),params})
      .pipe(finalize(()=>this.readingContacts.set(false))).subscribe({
        next:r=>{this.choices.set(r.content);if(!r.content.length)this.contactIssue.set('No contacts available to link.');},
        error:()=>this.contactIssue.set('Unable to load contacts. Choose without linking or try again.'),
      });
  }
  create(){
    this.createError.set('');
    if(this.saving()||!this.title.trim()||!this.dueDate||this.contactKind()&&this.contactId===null){
      this.createError.set('Enter a title and due date, and select a contact if you chose to link one.');return;
    }
    this.saving.set(true);
    this.writes.add(this.http.post<Task>('/api/tasks',{
      title:this.title,dueDate:this.dueDate,notes:this.notes,contactId:this.contactId,
    },{headers:this.headers()}).pipe(finalize(()=>this.saving.set(false))).subscribe({
      next:()=>{this.editing.set(false);this.notice.set('Task created.');this.filter.set('OPEN');this.load(0);},
      error:()=>this.createError.set('Unable to save task. Check the details and try again.'),
    }));
  }
  toggle(task:Task){
    if(this.changing()!==null)return;
    const completed=task.state==='OPEN';this.changing.set(task.id);
    this.error.set('');this.notice.set('');
    this.writes.add(this.http.patch<Task>('/api/tasks/'+task.id+'/status',{completed,version:task.version},
      {headers:this.headers()}).pipe(finalize(()=>this.changing.set(null))).subscribe({
        next:()=>{this.notice.set(completed?'Task completed.':'Task reopened.');this.load(this.page());},
        error:e=>{
          if(e.status===409){this.load(this.page());this.notice.set('This task changed elsewhere. The list was refreshed.');}
          else this.error.set('Unable to update the task.');
        },
      }));
  }
}
