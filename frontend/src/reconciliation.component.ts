import {CurrencyPipe} from '@angular/common';
import {A11yModule} from '@angular/cdk/a11y';
import {HttpClient, HttpErrorResponse, HttpHeaders} from '@angular/common/http';
import {Component, DestroyRef, Input, OnChanges, inject, signal} from '@angular/core';
import {takeUntilDestroyed} from '@angular/core/rxjs-interop';
import {FormsModule} from '@angular/forms';
import {MatButtonModule} from '@angular/material/button';
import {finalize, Subscription} from 'rxjs';

type Credit = {id:number; reference:string; creditDate:string; amount:number; status:'UNMATCHED'|'MATCHED';
 importedBy:string; importedAt:string; paymentId:number|null; matchedBy:string|null; matchedAt:string|null;};
type Payment = {id:number; reference:string; amount:number; method:string;};
type Page = {rows:Credit[]; hasNext:boolean};

@Component({
 selector:'crm-reconciliation',
 imports:[CurrencyPipe, FormsModule, MatButtonModule, A11yModule],
 templateUrl:'./reconciliation.component.html',
 styles:[`
 .bank-import { padding:1rem; }
 .bank-import h2 { margin-top:0; }
 .secondary { display:block; color:var(--muted,inherit); font-size:.8rem; }
 .bank-upload { display:flex; flex-wrap:wrap; gap:.6rem; align-items:center; }
 .bank-upload input { max-width:100%; }
 `]
})
export class ReconciliationComponent implements OnChanges {
 @Input({required:true}) token = '';
 private readonly http = inject(HttpClient);
 private readonly destroy = inject(DestroyRef);
 private listRequest?: Subscription;
 private paymentRequest?: Subscription;
 readonly rows = signal<Credit[]>([]);
 readonly choices = signal<Payment[]>([]);
 readonly page = signal(0);
 readonly hasNext = signal(false);
 readonly loading = signal(false);
 readonly importing = signal(false);
 readonly saving = signal(false);
 readonly error = signal('');
 readonly matchError = signal('');
 readonly message = signal('');
 readonly matching = signal<Credit|null>(null);
 selected?: File;
 paymentId:number|null = null;

 ngOnChanges():void { if(this.token) this.load(); }

 selectFile(event:Event):void {
  const input = event.target as HTMLInputElement;
  this.selected = input.files?.[0];
  this.error.set('');
  this.message.set('');
 }

 importCsv(input:HTMLInputElement):void {
  if (!this.selected || this.importing()) return;
  if (!this.selected.name.toLowerCase().endsWith('.csv') || this.selected.size > 256*1024) {
   this.error.set('Choose a .csv file up to 256 KiB.'); return;
  }
  const body = new FormData();
  body.append('file', this.selected);
  this.importing.set(true);
  this.error.set('');
  this.message.set('');
  this.http.post<{created:number}>('/api/reconciliation/import', body, {headers:this.headers()})
   .pipe(takeUntilDestroyed(this.destroy), finalize(()=>this.importing.set(false))).subscribe({
    next:r=>{this.selected=undefined;input.value='';this.message.set('Imported '+r.created+' bank credit(s).');this.page.set(0);this.load();},
    error:e=>this.error.set(this.detail(e, 'The CSV was not imported. Check its header, dates, amounts, and references.'))
   });
 }

 load():void {
  this.listRequest?.unsubscribe();
  this.loading.set(true);
  this.error.set('');
  this.listRequest = this.http.get<Page>('/api/reconciliation', {headers:this.headers(), params:{page:this.page(),size:25}})
   .pipe(takeUntilDestroyed(this.destroy), finalize(()=>this.loading.set(false))).subscribe({
    next:r=>{this.rows.set(r.rows);this.hasNext.set(r.hasNext);},
    error:e=>{this.rows.set([]);this.hasNext.set(false);this.error.set(this.detail(e,'Could not load bank credits.'));}
   });
 }

 move(by:number):void {
  if(this.loading() || this.page()+by<0 || (by>0&&!this.hasNext())) return;
  this.page.update(v=>v+by);this.load();
 }

 open(row:Credit):void {
  this.matchError.set('');this.message.set('');this.paymentId=null;this.choices.set([]);this.matching.set(row);
  this.paymentRequest?.unsubscribe();
  this.paymentRequest=this.http.get<{content:Payment[]}>('/api/payments',{headers:this.headers(),params:{page:0,size:100}})
   .pipe(takeUntilDestroyed(this.destroy)).subscribe({
    next:r=>this.choices.set(r.content.filter(p=>p.method!=='CASH' && p.amount===row.amount)),
    error:()=>this.choices.set([])
   });
 }

 choosePayment(event:Event):void {
  this.paymentId=Number((event.target as HTMLSelectElement).value)||null;
 }
 close():void {
  if(!this.saving()){this.paymentRequest?.unsubscribe();this.matching.set(null);}
 }
 match():void {
  const row=this.matching();
  if(!row||!this.paymentId||!Number.isSafeInteger(this.paymentId)||this.saving()) return;
  this.matchError.set('');this.saving.set(true);
  this.http.put<Credit>('/api/reconciliation/'+row.id+'/match',{paymentId:this.paymentId},{headers:this.headers()})
   .pipe(takeUntilDestroyed(this.destroy),finalize(()=>this.saving.set(false))).subscribe({
    next:()=>{this.matching.set(null);this.message.set('Linked '+row.reference+' to recorded payment #'+this.paymentId+'.');this.load();},
    error:e=>this.matchError.set(this.detail(e,'Unable to link this payment.'))
   });
 }

 private headers():HttpHeaders{return new HttpHeaders({Authorization:'Bearer '+this.token});}
 private detail(e:HttpErrorResponse,fallback:string):string {
  const d=e.error?.detail??e.error?.message;
  return typeof d==='string'&&d.trim()?d:fallback;
 }
}
