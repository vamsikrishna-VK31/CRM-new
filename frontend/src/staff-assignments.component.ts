import {DatePipe} from '@angular/common';
import {HttpClient, HttpErrorResponse, HttpHeaders} from '@angular/common/http';
import {ChangeDetectionStrategy, Component, DestroyRef, Input, OnChanges, OnDestroy, inject, signal} from '@angular/core';
import {takeUntilDestroyed} from '@angular/core/rxjs-interop';
import {FormsModule} from '@angular/forms';
import {MatButtonModule} from '@angular/material/button';
import {Subscription, finalize} from 'rxjs';
import {StaffHistoryComponent} from './staff-history.component';

type Kind='LEAD'|'ORDER';
type Choice={id:number;name?:string;reference?:string;stage?:string;state?:string};
type Row={id:number;version:number;kind:Kind;recordId:number;label:string;state:string;active:boolean;assignedAt:string;releasedAt:string|null};
type Listing={rows:Row[];page:number;hasNext:boolean;activeLeads:number;wonLeads:number;activeOrders:number;deliveredOrders:number};

@Component({
 selector:'crm-staff-assignments',
 imports:[FormsModule,MatButtonModule,DatePipe,StaffHistoryComponent],
 changeDetection:ChangeDetectionStrategy.OnPush,
 styles:[`
 :host{display:block;margin-bottom:1rem}.assignment-form{margin:.75rem 0}
 .assignment-metrics{display:flex;gap:.75rem;flex-wrap:wrap;margin:1rem 0}
 .assignment-metrics span{border:1px solid var(--border,#dbe3ee);padding:.5rem .75rem;border-radius:.6rem}
 .assignment-metrics b{margin-right:.35rem}.assignment-note{margin:.5rem 0 1rem}
 .assignment-options{display:flex;align-items:center;gap:.25rem;flex-wrap:wrap}
 `],
 template:`
 <article class="panel" aria-labelledby="staff-assignment-title">
  <h2 id="staff-assignment-title">Assignments for {{name}}</h2>
  @if(listing();as workload){
   <div class="assignment-metrics" aria-label="Current assignment outcomes">
    <span><b>{{workload.activeLeads}}</b>Assigned leads</span><span><b>{{workload.wonLeads}}</b>Won leads</span>
    <span><b>{{workload.activeOrders}}</b>Assigned pipeline records</span><span><b>{{workload.deliveredOrders}}</b>Delivered orders</span>
   </div>
   <p class="assignment-note">Outcomes reflect records currently assigned to this employee, not a historical performance score.</p>
  }
  @if(active&&editable){
   <form class="assignment-form" (ngSubmit)="assign()">
    <div class="fields">
     <label>Record type<select aria-label="Record type" name="kind" [ngModel]="kind()" (ngModelChange)="choose($event)" [disabled]="saving()">
      <option value="LEAD">Lead</option><option value="ORDER">Sales pipeline record</option>
     </select></label>
     <label>Record<select aria-label="Assignment record" name="record" [(ngModel)]="recordId" [disabled]="saving()||loadingChoices()" required>
      <option [ngValue]="null">{{loadingChoices()?'Loading records…':'Select a record'}}</option>
      @for(option of choices();track option.id){<option [ngValue]="option.id">{{option.name ?? option.reference ?? option.id}} · {{format(option.stage ?? option.state ?? '')}}</option>}
     </select></label>
    </div>
    <div class="assignment-options" aria-label="Assignment actions">
     <button type="button" mat-button [disabled]="saving()||loadingChoices()||choicePage()===0" (click)="loadChoices(choicePage()-1)">Earlier page</button>
     <span>Page {{choicePage()+1}}</span>
     <button type="button" mat-button [disabled]="saving()||loadingChoices()||!moreChoices()" (click)="loadChoices(choicePage()+1)">Next page</button>
     <button type="submit" mat-flat-button [disabled]="saving()||recordId===null||loadingChoices()">Assign record</button>
    </div>
   </form>
  } @else {<p>Inactive employees cannot receive new assignments.</p>}
  @if(choiceError()){<p class="error" role="alert">{{choiceError()}}</p>}
  @if(error()){<p class="error" role="alert">{{error()}}</p>}
  @if(notice()){<p role="status">{{notice()}}</p>}
  @if(loading()){<p role="status">Loading assignments…</p>}
  @if(listing();as data){
   @if(data.rows.length){
    <div class="table-scroll" tabindex="0" aria-label="Employee assignments">
     <table><thead><tr><th scope="col">Record</th><th scope="col">Stage</th><th scope="col">Assigned</th><th scope="col">Status</th><th scope="col">Action</th></tr></thead>
      <tbody>@for(item of data.rows;track item.id){<tr>
       <td><b>{{item.label}}</b><br>{{item.kind==='LEAD'?'Lead':'Sales pipeline'}}</td><td>{{format(item.state)}}</td>
       <td>{{item.assignedAt|date:'mediumDate':'+0530'}}</td><td>{{item.active?'Assigned':'Released'}}</td>
       <td>@if(item.active&&editable){
        @if(pending()===item.id){
         <button type="button" mat-button [disabled]="saving()" (click)="release(item)">Confirm release</button>
         <button type="button" mat-button [disabled]="saving()" (click)="pending.set(null)">Keep assignment</button>
        } @else {<button type="button" mat-button [disabled]="saving()" (click)="pending.set(item.id)">Release</button>}
       }</td>
      </tr>}</tbody>
     </table>
    </div>
   } @else {<p class="empty">No assignments for this employee.</p>}
   <div class="pager" aria-label="Assignment history pages">
    <button type="button" mat-button [disabled]="loading()||saving()||data.page===0" (click)="load(data.page-1)">Previous</button>
    <span>Page {{data.page+1}}</span>
    <button type="button" mat-button [disabled]="loading()||saving()||!data.hasNext" (click)="load(data.page+1)">Next</button>
   </div>
  }
 </article>
 <crm-staff-history [token]="token" [employeeId]="employeeId" [refresh]="historyRevision()" />
 `,
})
export class StaffAssignmentsComponent implements OnChanges,OnDestroy {
 @Input({required:true}) token='';
 @Input() editable = true;
 @Input({required:true}) employeeId=0;
 @Input({required:true}) name='';
 @Input({required:true}) active=false;
 private readonly http=inject(HttpClient);
 private readonly destroy=inject(DestroyRef);
 private viewRequest?:Subscription;
 private choiceRequest?:Subscription;
 readonly kind=signal<Kind>('LEAD');
 readonly listing=signal<Listing|null>(null);
 readonly choices=signal<Choice[]>([]);
 readonly choicePage=signal(0);
 readonly moreChoices=signal(false);
 readonly loading=signal(false);
 readonly loadingChoices=signal(false);
 readonly saving=signal(false);
 readonly pending=signal<number|null>(null);
 readonly choiceError=signal('');
 readonly error=signal('');
 readonly notice=signal('');
 readonly historyRevision=signal(0);
 recordId:number|null=null;
 private auth(){return new HttpHeaders({Authorization:'Bearer '+this.token});}
 private url(){return '/api/employees/'+this.employeeId+'/assignments';}
 ngOnChanges(){if(this.employeeId&&this.token){this.notice.set('');this.listing.set(null);this.load(0);if(this.active)this.loadChoices(0);}}
 ngOnDestroy(){this.viewRequest?.unsubscribe();this.choiceRequest?.unsubscribe();}
 choose(kind:Kind){this.kind.set(kind);this.loadChoices(0);}
 format(value:string){return value?.toLowerCase().replaceAll('_',' ')||'Unknown';}
 load(page:number){
  this.viewRequest?.unsubscribe();this.loading.set(true);this.error.set('');this.pending.set(null);
  this.viewRequest=this.http.get<Listing>(this.url(),{headers:this.auth(),params:{page,size:25}})
   .pipe(finalize(()=>this.loading.set(false))).subscribe({next:v=>this.listing.set(v),error:()=>this.error.set('Unable to load employee assignments.')});
 }
 loadChoices(page:number){
  this.choiceRequest?.unsubscribe();this.loadingChoices.set(true);this.choiceError.set('');this.recordId=null;
  this.choiceRequest=this.http.get<{content:Choice[];totalPages:number}>(this.kind()==='LEAD'?'/api/leads':'/api/orders',
   {headers:this.auth(),params:{page,size:25}}).pipe(finalize(()=>this.loadingChoices.set(false))).subscribe({
    next:v=>{this.choicePage.set(page);this.choices.set(v.content);this.moreChoices.set(page+1<v.totalPages);},
    error:()=>{this.choices.set([]);this.moreChoices.set(false);this.choiceError.set('Unable to load records for assignment.');},
   });
 }
 assign(){
  if(!this.active||this.recordId===null||this.saving())return;
  this.write(this.url(),{kind:this.kind(),recordId:this.recordId},'Assignment saved.');
 }
 release(row:Row){
  if(this.pending()!==row.id||this.saving())return;
  this.write(this.url()+'/'+row.id+'/release',{version:row.version},'Assignment released.');
 }
 private write(url:string,payload:object,message:string){
  this.saving.set(true);this.error.set('');this.notice.set('');
  this.http.post<Row>(url,payload,{headers:this.auth()}).pipe(takeUntilDestroyed(this.destroy),finalize(()=>this.saving.set(false))).subscribe({
   next:()=>{this.recordId=null;this.notice.set(message);this.load(0);this.historyRevision.update(x=>x+1);},
   error:(e:HttpErrorResponse)=>{this.pending.set(null);this.error.set(e.status===409?(e.error?.detail??'This record is already assigned or has changed. Refresh the page before retrying.'):'Unable to save the assignment.');},
  });
 }
}
