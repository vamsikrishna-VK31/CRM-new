import {HttpClient, HttpHeaders, HttpParams} from '@angular/common/http';
import {ChangeDetectionStrategy, Component, Input, OnDestroy, OnInit, inject, signal} from '@angular/core';
import {FormsModule} from '@angular/forms';
import {MatButtonModule} from '@angular/material/button';
import {Subscription, finalize} from 'rxjs';
import {StaffAssignmentsComponent} from './staff-assignments.component';

type Employee={id:number;version:number;employeeCode:string;name:string;department:string;email:string|null;active:boolean};
type AttendanceStatus='PRESENT'|'HALF_DAY'|'ABSENT'|'LEAVE';
type Attendance={id:number;version:number;employeeId:number;employeeCode:string|null;employeeName:string|null;
  attendanceDate:string;status:AttendanceStatus;recordedBy:string};
type Listing<T>={rows:T[];page:number;size:number;hasNext:boolean};

@Component({
 selector:'crm-employees',
 changeDetection:ChangeDetectionStrategy.OnPush,
 imports:[FormsModule,MatButtonModule,StaffAssignmentsComponent],
 styles:[`
   .staff-actions{display:flex;gap:.5rem;flex-wrap:wrap;align-items:center}
   .staff-form{margin-bottom:1rem}.staff-form label{min-width:0}
   .staff-form .staff-checkbox,.staff-filter{display:flex;align-items:center;gap:.5rem}
   .staff-checkbox input,.staff-filter input{width:auto;min-width:auto}
   .staff-caption{width:1px;height:1px;position:absolute;clip-path:inset(50%);overflow:hidden}
   .staff-subtle{color:var(--muted,#64748b);font-size:.85rem;overflow-wrap:anywhere}
   .staff-tools{flex-wrap:wrap;gap:.75rem}
   .staff-panel nav{display:flex;gap:.5rem;flex-wrap:wrap;margin-bottom:1rem}
 `],
 template:`
  <div class="staff-panel">
   <nav aria-label="Employee views">
    <button type="button" mat-stroked-button [attr.aria-pressed]="mode()==='directory'" (click)="switch('directory')">Directory</button>
    <button type="button" mat-stroked-button [attr.aria-pressed]="mode()==='attendance'" (click)="switch('attendance')">Attendance</button>
   </nav>
   @if(assignmentEmployee();as person){
    <button type="button" mat-button (click)="assignmentEmployee.set(null)">Back to employee directory</button>
    @for(selected of [person];track selected.id){<crm-staff-assignments [editable]="editable" [token]="token" [employeeId]="selected.id" [name]="selected.name" [active]="selected.active" />}
   } @else {
   @if(employeeDraft();as record){
    <article class="panel staff-form"><h2 id="staff-form-title">{{record.id ? 'Edit employee' : 'Add employee'}}</h2>
     <form aria-labelledby="staff-form-title" (ngSubmit)="saveEmployee()">
      <div class="fields">
       <label>Employee code<input name="code" maxlength="32" required [(ngModel)]="record.employeeCode"></label>
       <label>Name<input name="name" maxlength="180" required [(ngModel)]="record.name"></label>
       <label>Department<input name="department" maxlength="120" required [(ngModel)]="record.department"></label>
       <label>Work email (optional)<input name="email" maxlength="254" type="email" [(ngModel)]="record.email"></label>
       <label class="staff-checkbox"><input type="checkbox" name="active" [(ngModel)]="record.active"> Active employee</label>
      </div>
      @if(formError()){<p class="error" role="alert">{{formError()}}</p>}
      <div class="form-actions">
       <button type="button" mat-button [disabled]="saving()" (click)="employeeDraft.set(null)">Cancel</button>
       <button type="submit" mat-flat-button [disabled]="saving()">Save employee</button>
      </div>
     </form>
    </article>
   }
   @if(attendanceDraft();as record){
    <article class="panel staff-form"><h2 id="attendance-form-title">{{record.version===null ? 'Record attendance' : 'Correct attendance'}} for {{record.name}}</h2>
     <form aria-labelledby="attendance-form-title" (ngSubmit)="saveAttendance()">
      <div class="fields">
       <label>Date (IST)<input type="date" name="date" [(ngModel)]="record.date" [readonly]="record.version!==null" required></label>
       <label>Status<select name="status" [(ngModel)]="record.status">
        <option value="PRESENT">Present</option><option value="HALF_DAY">Half day</option><option value="ABSENT">Absent</option><option value="LEAVE">Leave</option>
       </select></label>
      </div>
      @if(formError()){<p class="error" role="alert">{{formError()}}</p>}
      <div class="form-actions">
       <button type="button" mat-button [disabled]="saving()" (click)="attendanceDraft.set(null)">Cancel</button>
       <button type="submit" mat-flat-button [disabled]="saving()">Save attendance</button>
      </div>
     </form>
    </article>
   }
   <article class="panel">
    <div class="table-toolbar staff-tools">
     @if(mode()==='directory'){
      <h2>Employee directory</h2>
      <label class="staff-filter"><input name="activeOnly" type="checkbox" [ngModel]="activeOnly()" (ngModelChange)="filterActive($event)"> Active only</label>
      @if(editable){<button type="button" mat-flat-button [disabled]="saving()" (click)="openEmployee()">Add employee</button>}
     } @else {
      <div><h2>Attendance history</h2><p>{{selectedEmployee()?.name || 'All staff'}} · Dates are in IST</p></div>
      @if(selectedEmployee()){<button type="button" mat-button (click)="switch('attendance')">All employees</button>}
     }
    </div>
    @if(notice()){<p role="status">{{notice()}}</p>}
    @if(error()){<p class="error" role="alert">{{error()}}</p>}
    @if(loading()){<p role="status">Loading employee records…</p>}
    @else if(mode()==='directory'){
     @if(employees().length){
      <div class="table-scroll" tabindex="0" aria-label="Employee directory table">
       <table><caption class="staff-caption">Employee directory</caption><thead><tr><th scope="col">Code</th><th scope="col">Employee</th><th scope="col">Department</th><th scope="col">Status</th><th scope="col">Actions</th></tr></thead>
        <tbody>@for(e of employees();track e.id){<tr>
         <td>{{e.employeeCode}}</td><td><b>{{e.name}}</b>@if(e.email){<div class="staff-subtle">{{e.email}}</div>}</td>
         <td>{{e.department}}</td><td>{{e.active ? 'Active' : 'Inactive'}}</td>
         <td><div class="staff-actions">
          @if(editable){<button type="button" mat-button [disabled]="saving()" (click)="openEmployee(e)">Edit</button>}
          <button type="button" mat-button [disabled]="saving()" (click)="assignmentEmployee.set(e)">Assignments</button>
          @if(editable){<button type="button" mat-button [disabled]="saving()||!e.active" (click)="openAttendance(e)">Record attendance</button>}
          <button type="button" mat-button [disabled]="saving()" (click)="switch('attendance',e)">History</button>
         </div></td>
        </tr>}</tbody>
       </table>
      </div>
     } @else {<div class="empty">No employees match this view.</div>}
    } @else {
     @if(attendance().length){
      <div class="table-scroll" tabindex="0" aria-label="Attendance history table">
       <table><caption class="staff-caption">Attendance history</caption><thead><tr><th scope="col">Employee</th><th scope="col">Date</th><th scope="col">Status</th><th scope="col">Recorded by</th><th scope="col">Actions</th></tr></thead>
        <tbody>@for(a of attendance();track a.id){<tr>
         <td>{{a.employeeName || a.employeeId}}<div class="staff-subtle">{{a.employeeCode}}</div></td>
         <td>{{a.attendanceDate}}</td><td>{{statusLabel(a.status)}}</td><td>{{a.recordedBy}}</td>
         <td>@if(editable){<button type="button" mat-button [disabled]="saving()" (click)="editAttendance(a)">Correct</button>}</td>
        </tr>}</tbody>
       </table>
      </div>
     } @else {<div class="empty">No attendance records found.</div>}
    }
    <div class="pager" role="group" aria-label="Employee workspace pages">
     <button type="button" mat-button [disabled]="loading()||page()===0" (click)="load(page()-1)">Previous</button>
     <span>Page {{page()+1}}</span>
     <button type="button" mat-button [disabled]="loading()||!hasNext()" (click)="load(page()+1)">Next</button>
    </div>
   </article>
   }
  </div>
 `,
})
export class EmployeesComponent implements OnInit,OnDestroy {
 @Input({required:true}) token='';
 @Input() editable = true;
 private http=inject(HttpClient);
 private read?:Subscription;
 private writes=new Subscription();
 readonly mode=signal<'directory'|'attendance'>('directory');
 readonly selectedEmployee=signal<Employee|null>(null);
 readonly assignmentEmployee=signal<Employee|null>(null);
 readonly activeOnly=signal(false);
 readonly employees=signal<Employee[]>([]);
 readonly attendance=signal<Attendance[]>([]);
 readonly page=signal(0);
 readonly hasNext=signal(false);
 readonly loading=signal(false);
 readonly saving=signal(false);
 readonly error=signal('');
 readonly notice=signal('');
 readonly formError=signal('');
 readonly employeeDraft=signal<Partial<Employee>|null>(null);
 readonly attendanceDraft=signal<{employeeId:number;name:string;date:string;version:number|null;status:AttendanceStatus}|null>(null);
 private headers(){return new HttpHeaders({Authorization:'Bearer '+this.token});}
 ngOnInit(){this.load(0);}
 ngOnDestroy(){this.read?.unsubscribe();this.writes.unsubscribe();}
 switch(mode:'directory'|'attendance', employee:Employee|null=null){
  if(this.saving())return;
  this.mode.set(mode);this.assignmentEmployee.set(null);this.selectedEmployee.set(employee);this.employeeDraft.set(null);this.attendanceDraft.set(null);
  this.notice.set('');this.load(0);
 }
 filterActive(active:boolean){this.activeOnly.set(active);this.load(0);}
 load(page:number){
  this.read?.unsubscribe();this.loading.set(true);this.error.set('');
  let params=new HttpParams().set('page',page).set('size',25);
  const mode=this.mode(),person=this.selectedEmployee();
  if(mode==='directory')params=params.set('activeOnly',this.activeOnly());
  else if(person) params=params.set('employeeId',person.id);
  this.read=this.http.get<Listing<Employee|Attendance>>(mode==='directory'?'/api/employees':'/api/employees/attendance',
   {headers:this.headers(),params}).pipe(finalize(()=>this.loading.set(false))).subscribe({
    next:r=>{
      if(mode==='directory')this.employees.set(r.rows as Employee[]);
      else this.attendance.set(r.rows as Attendance[]);
      this.page.set(r.page);this.hasNext.set(r.hasNext);
    },
    error:()=>{this.error.set('Unable to load employee records.');this.employees.set([]);this.attendance.set([]);this.hasNext.set(false);},
  });
 }
 openEmployee(e?:Employee){
  this.formError.set('');this.attendanceDraft.set(null);
  this.employeeDraft.set(e?{...e}:{employeeCode:'',name:'',department:'',email:'',active:true});
 }
 openAttendance(e:Employee){
  this.formError.set('');this.employeeDraft.set(null);
  const parts=new Intl.DateTimeFormat('en-CA',{timeZone:'Asia/Kolkata',year:'numeric',month:'2-digit',day:'2-digit'}).formatToParts(new Date());
  const value=(type:string)=>parts.find(p=>p.type===type)?.value||'';
  const today=value('year')+'-'+value('month')+'-'+value('day');
  this.attendanceDraft.set({employeeId:e.id,name:e.name,date:today,version:null,status:'PRESENT'});
 }
 editAttendance(a:Attendance){
  this.formError.set('');this.employeeDraft.set(null);
  this.attendanceDraft.set({employeeId:a.employeeId,name:a.employeeName||String(a.employeeId),date:a.attendanceDate,version:a.version,status:a.status});
 }
 statusLabel(status:AttendanceStatus){return {PRESENT:'Present',HALF_DAY:'Half day',ABSENT:'Absent',LEAVE:'Leave'}[status];}
 saveEmployee(){
  const d=this.employeeDraft();
  if(this.saving()||!d)return;
  if(!d.name?.trim()||!d.department?.trim()||!d.employeeCode?.trim()){
   this.formError.set('Enter an employee code, name, and department.');return;
  }
  if(!/^[a-zA-Z0-9][a-zA-Z0-9_-]{0,31}$/.test(d.employeeCode.trim())){
   this.formError.set('Use letters, numbers, hyphens, or underscores for the employee code.');return;
  }
  this.saving.set(true);this.formError.set('');
  const data={...d,employeeCode:d.employeeCode.trim(),email:d.email?.trim()||null};
  const request=d.id?this.http.put('/api/employees/'+d.id,data,{headers:this.headers()})
   :this.http.post('/api/employees',data,{headers:this.headers()});
  this.writes.add(request.pipe(finalize(()=>this.saving.set(false))).subscribe({
   next:()=>{this.employeeDraft.set(null);this.notice.set('Employee saved.');this.load(0);},
   error:e=>this.formError.set(e.status===409?'The employee code is already in use or this employee changed. Refresh before trying again.':'Unable to save the employee. Check the details.'),
  }));
 }
 saveAttendance(){
  const a=this.attendanceDraft();
  if(this.saving()||!a?.date)return;
  this.saving.set(true);this.formError.set('');
  this.writes.add(this.http.put('/api/employees/'+a.employeeId+'/attendance/'+encodeURIComponent(a.date),
   {status:a.status,version:a.version},{headers:this.headers()}).pipe(finalize(()=>this.saving.set(false))).subscribe({
    next:()=>{this.attendanceDraft.set(null);this.notice.set('Attendance saved.');if(this.mode()==='attendance')this.load(0);},
    error:e=>this.formError.set(e.status===409?'An entry already exists or changed. Open attendance history to correct it.':'Unable to save attendance. Check the date and employee.'),
   }));
 }
}
