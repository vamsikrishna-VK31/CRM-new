import {A11yModule} from '@angular/cdk/a11y';
import {Component,Input,OnInit,OnDestroy,inject,signal} from '@angular/core';
import {HttpClient,HttpHeaders} from '@angular/common/http';
import {FormsModule} from '@angular/forms';
import {CurrencyPipe} from '@angular/common';
import {MatButtonModule} from '@angular/material/button';
import {Subscription} from 'rxjs';
type Expense={id:number;reference:string;category:string;amount:number;expenseDate:string;description:string};
@Component({selector:'crm-expenses',imports:[FormsModule,CurrencyPipe,MatButtonModule,A11yModule],template:`
<div class="kpi-grid">@for(item of metrics;track item.key){<article class="panel kpi"><p>{{item.label}}</p><strong>{{summary()[item.key] == null ? '—' : (summary()[item.key]|currency:'INR')}}</strong></article>}</div>
<article class="panel"><div class="table-toolbar"><h2>Expense history</h2>@if(editable){<button mat-flat-button (click)="open()">Add expense</button>}</div>
@if(error()){<p role="alert" class="error">{{error()}}</p>}
@if(loading()){<p role="status">Loading…</p>}@else{<div class="table-scroll" tabindex="0" aria-label="Scrollable records"><table><thead><tr><th>Reference</th><th>Date</th><th>Category</th><th>Description</th><th>Amount</th></tr></thead><tbody>@for(e of rows();track e.id){<tr><td>{{e.reference}}</td><td>{{e.expenseDate}}</td><td>{{e.category}}</td><td>{{e.description}}</td><td>{{e.amount|currency:'INR'}}</td></tr>}</tbody></table></div>@if(!rows().length){<div class="empty">No expenses recorded.</div>}}
<div class="pager"><button mat-button [disabled]="page()===0||loading()" (click)="move(-1)">Previous</button><span>Page {{page()+1}}</span><button mat-button [disabled]="(page()+1)*25>=total()||loading()" (click)="move(1)">Next</button></div></article>
@if(editing()){<div class="modal-backdrop"><section class="panel modal" role="dialog" aria-modal="true" aria-label="Add expense" cdkTrapFocus [cdkTrapFocusAutoCapture]="true" (keydown.escape)="!busy()&&editing.set(false)"><h2>Record expense</h2><form (ngSubmit)="save()"><div class="fields"><label>Reference<input name="reference" [(ngModel)]="reference" required maxlength="80"></label><label>Category<select name="category" [(ngModel)]="category">@for(c of categories;track c){<option [value]="c">{{c}}</option>}</select></label><label>Amount (INR)<input name="amount" type="number" min="0.01" step="0.01" [(ngModel)]="amount" required></label><label>Date<input name="date" type="date" [(ngModel)]="date" required></label></div><label>Description<textarea name="description" [(ngModel)]="description" maxlength="500" required></textarea></label>@if(error()){<p class="error" role="alert">{{error()}}</p>}<div class="form-actions"><button mat-button type="button" [disabled]="busy()" (click)="editing.set(false)">Cancel</button><button mat-flat-button type="submit" [disabled]="busy()">Save expense</button></div></form></section></div>}
`})
export class ExpensesComponent implements OnInit,OnDestroy{
 @Input({required:true}) token='';
 @Input() editable = true;private http=inject(HttpClient);private subs=new Subscription();private read?:Subscription;
 rows=signal<Expense[]>([]);summary=signal<Record<string,number>>({});page=signal(0);total=signal(0);loading=signal(false);busy=signal(false);editing=signal(false);error=signal('');
 metrics=[{key:'total',label:'Total expenses'},{key:'monthly',label:'Monthly expenses'},{key:'yearly',label:'Yearly expenses'}];categories=['OFFICE','EMPLOYEE','UTILITY','RENT','TRAVEL','OTHER'];reference='';category='OFFICE';amount:number|null=null;date='';description='';
 private headers(){return new HttpHeaders({Authorization:'Bearer '+this.token})}
 ngOnInit(){this.load()}ngOnDestroy(){this.read?.unsubscribe();this.subs.unsubscribe()}
 load(){this.read?.unsubscribe();this.loading.set(true);this.error.set('');this.read=this.http.get<{content:Expense[];totalElements:number}>('/api/expenses?page='+this.page()+'&size=25',{headers:this.headers()}).subscribe({next:r=>{this.rows.set(r.content);this.total.set(r.totalElements);this.loading.set(false)},error:()=>{this.loading.set(false);this.error.set('Unable to load expenses.')}});this.subs.add(this.http.get<Record<string,number>>('/api/expenses/summary',{headers:this.headers()}).subscribe({next:r=>this.summary.set(r),error:()=>this.summary.set({})}))}
 move(n:number){this.page.update(v=>Math.max(0,v+n));this.load()}
 open(){this.reference='';this.category='OFFICE';this.amount=null;this.date='';this.description='';this.error.set('');this.editing.set(true)}
 save(){if(this.busy()||!this.amount||this.amount<=0||!this.reference.trim()||!this.date||!this.description.trim())return;this.busy.set(true);this.error.set('');this.subs.add(this.http.post('/api/expenses',{reference:this.reference,category:this.category,amount:this.amount,expenseDate:this.date,description:this.description},{headers:this.headers()}).subscribe({next:()=>{this.busy.set(false);this.editing.set(false);this.page.set(0);this.load()},error:()=>{this.busy.set(false);this.error.set('Unable to save. Check date, amount and unique reference.')}}))}
}
