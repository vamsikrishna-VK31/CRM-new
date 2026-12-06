import {DatePipe} from '@angular/common';
import {HttpClient,HttpHeaders} from '@angular/common/http';
import {ChangeDetectionStrategy,Component,Input,OnChanges,OnDestroy,inject,signal} from '@angular/core';
import {FormsModule} from '@angular/forms';
import {MatButtonModule} from '@angular/material/button';
import {Subscription,finalize} from 'rxjs';

type HistoryRow={id:number;label:string;releaseState:string|null;assignedAt:string;assignedBy:string;releasedAt:string;releasedBy:string};
type HistoryPage={rows:HistoryRow[];page:number;hasNext:boolean};
type Performance={from:string;to:string;attendance:{present:number;halfDay:number;absent:number;leave:number};
  assignments:{started:number;released:number};outcomes:{wonLeads:number;lostLeads:number;fullyDeliveredOrders:number;
    partlyDeliveredClosedOrders:number;cancelledOrders:number};
  evidence:{id:number;kind:string;recordId:number;outcome:string;recordedAt:string}[];page:number;hasNext:boolean};
type Tab='history'|'performance';

@Component({
 selector:'crm-staff-history',
 imports:[FormsModule,MatButtonModule,DatePipe],
 changeDetection:ChangeDetectionStrategy.OnPush,
 styles:[`
  .staff-tabs,.staff-range,.staff-counts{display:flex;align-items:end;flex-wrap:wrap;gap:.65rem;margin-block:.75rem}
  .staff-counts{align-items:stretch}.staff-counts div{padding:.65rem;border:1px solid var(--line);border-radius:.6rem}
  .staff-counts dt{font-size:.8rem;color:var(--muted)}.staff-counts dd{margin:0;font-variant-numeric:tabular-nums;font-weight:700}
  .staff-range label{padding:0}.staff-range input{display:block}
  .staff-note{font-size:.85rem;color:var(--muted);margin-block:.65rem}
 `],
 template:`
  <article class="panel" aria-labelledby="staff-evidence-title">
   <h2 id="staff-evidence-title">Historical employee records</h2>
   <nav class="staff-tabs" aria-label="Historical record views">
    <button mat-button type="button" [attr.aria-pressed]="tab()==='history'" (click)="show('history')">Assignment history</button>
    <button mat-button type="button" [attr.aria-pressed]="tab()==='performance'" (click)="show('performance')">Period performance</button>
   </nav>
   @if(error()){<p class="error" role="alert">{{error()}}</p>}
   @if(loading()){<p role="status">Loading historical records…</p>}
   @if(tab()==='history'){
    <p class="staff-note">Released assignments stay in this history after reassignment. Older entries may lack the record's stage at release.</p>
    @if(history();as data){
     @if(data.rows.length){
      <div class="table-scroll" tabindex="0" aria-label="Released assignment history">
       <table><thead><tr><th scope="col">Record</th><th scope="col">Stage at release</th><th scope="col">Assigned (IST)</th><th scope="col">Released (IST)</th></tr></thead>
        <tbody>@for(item of data.rows;track item.id){
         <tr><td>{{item.label}}</td><td>{{format(item.releaseState)}}</td><td>{{item.assignedAt|date:'medium':'+0530'}}<br>{{item.assignedBy}}</td>
          <td>{{item.releasedAt|date:'medium':'+0530'}}<br>{{item.releasedBy}}</td></tr>
        }</tbody>
       </table>
      </div>
     } @else {<p>No released assignments have been recorded for this employee.</p>}
     <div class="pager" aria-label="Released assignment pages">
      <button mat-button type="button" [disabled]="loading()||data.page===0" (click)="load(data.page-1)">Previous</button>
      <span>Page {{data.page+1}}</span>
      <button mat-button type="button" [disabled]="loading()||!data.hasNext" (click)="load(data.page+1)">Next</button>
     </div>
    }
   } @else {
    <form class="staff-range" aria-label="Performance date range" (ngSubmit)="apply()">
     <label>From (IST)<input type="date" name="from" [(ngModel)]="from" required [max]="to||today"></label>
     <label>Through (IST)<input type="date" name="to" [(ngModel)]="to" required [min]="from" [max]="today"></label>
     <button mat-flat-button type="submit" [disabled]="loading()||!from||!to">Apply range</button>
    </form>
    <p class="staff-note">These are dated records, not an employee rating. A day without an attendance record is unknown,
     not absent. Only the first terminal outcome captured after this update is shown, attributed to the employee assigned at that moment.</p>
    @if(performance();as data){
     <p>Showing {{data.from}} through {{data.to}} (IST)</p>
     <dl class="staff-counts">
      <div><dt>Present days</dt><dd>{{data.attendance.present}}</dd></div><div><dt>Half days</dt><dd>{{data.attendance.halfDay}}</dd></div>
      <div><dt>Recorded absent</dt><dd>{{data.attendance.absent}}</dd></div><div><dt>Leave days</dt><dd>{{data.attendance.leave}}</dd></div>
      <div><dt>Assignments started</dt><dd>{{data.assignments.started}}</dd></div><div><dt>Assignments released</dt><dd>{{data.assignments.released}}</dd></div>
      <div><dt>Won leads</dt><dd>{{data.outcomes.wonLeads}}</dd></div><div><dt>Lost leads</dt><dd>{{data.outcomes.lostLeads}}</dd></div>
      <div><dt>Fully delivered orders</dt><dd>{{data.outcomes.fullyDeliveredOrders}}</dd></div>
      <div><dt>Partial orders closed</dt><dd>{{data.outcomes.partlyDeliveredClosedOrders}}</dd></div>
      <div><dt>Cancelled orders</dt><dd>{{data.outcomes.cancelledOrders}}</dd></div>
     </dl>
     @if(data.evidence.length){
      <div class="table-scroll" tabindex="0" aria-label="Recorded outcomes">
       <table><thead><tr><th scope="col">Record</th><th scope="col">Outcome</th><th scope="col">Recorded (IST)</th></tr></thead>
        <tbody>@for(item of data.evidence;track item.id){<tr>
         <td>{{item.kind==='LEAD'?'Lead':'Order'}} #{{item.recordId}}</td><td>{{format(item.outcome)}}</td>
         <td>{{item.recordedAt|date:'medium':'+0530'}}</td>
        </tr>}</tbody>
       </table>
      </div>
      <div class="pager" aria-label="Outcome evidence pages">
       <button mat-button type="button" [disabled]="loading()||data.page===0" (click)="load(data.page-1)">Previous</button>
       <span>Page {{data.page+1}}</span>
       <button mat-button type="button" [disabled]="loading()||!data.hasNext" (click)="load(data.page+1)">Next</button>
      </div>
     } @else {<p>No recorded terminal outcomes for this period.</p>}
    }
   }
  </article>
 `,
})
export class StaffHistoryComponent implements OnChanges,OnDestroy {
 @Input({required:true}) token='';
 @Input({required:true}) employeeId=0;
 @Input() refresh=0;
 private readonly http=inject(HttpClient);
 private request?:Subscription;
 readonly today=new Date(Date.now()+330*60_000).toISOString().slice(0,10);
 from=this.today.slice(0,8)+'01';
 to=this.today;
 private range={from:this.from,to:this.to};
 readonly tab=signal<Tab>('history');
 readonly history=signal<HistoryPage|null>(null);
 readonly performance=signal<Performance|null>(null);
 readonly error=signal('');
 readonly loading=signal(false);
 ngOnChanges(){if(this.employeeId&&this.token){this.history.set(null);this.performance.set(null);this.load(0);}}
 ngOnDestroy(){this.request?.unsubscribe();}
 show(tab:Tab){if(this.tab()!==tab){this.tab.set(tab);this.load(0);}}
 format(state:string|null){return state?.toLowerCase().replaceAll('_',' ')||'Not captured';}
 apply(){
  if(!this.from||!this.to||this.from>this.to||this.to>this.today){this.error.set('Choose a valid date range ending today or earlier.');return;}
  this.range={from:this.from,to:this.to};this.load(0);
 }
 load(page:number){
  this.request?.unsubscribe();this.loading.set(true);this.error.set('');
  const options={headers:new HttpHeaders({Authorization:'Bearer '+this.token}),params:{page,size:25}};
  const base='/api/employees/'+this.employeeId;
  if(this.tab()==='history'){
   this.request=this.http.get<HistoryPage>(base+'/assignments/history',options).pipe(finalize(()=>this.loading.set(false)))
    .subscribe({next:v=>this.history.set(v),error:()=>this.error.set('Unable to load assignment history.')});
  }else{
   this.request=this.http.get<Performance>(base+'/performance',{...options,params:{...options.params,...this.range}})
    .pipe(finalize(()=>this.loading.set(false))).subscribe({next:v=>this.performance.set(v),
     error:e=>this.error.set(e.status===400?'Choose up to 366 IST dates.':'Unable to load employee performance.')});
  }
 }
}
