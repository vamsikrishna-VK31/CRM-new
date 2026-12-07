import {ChangeDetectionStrategy,Component,DestroyRef,effect,inject,input,output,signal,untracked} from '@angular/core';
import {HttpClient,HttpHeaders} from '@angular/common/http';
import {FormsModule} from '@angular/forms';
import {MatButtonModule} from '@angular/material/button';
import {takeUntilDestroyed} from '@angular/core/rxjs-interop';

export type ContactFilter={query?:string;tag?:string;stage?:string;segment?:string};
type Saved={id:number;name:string;filter:ContactFilter};
const stages=['NEW','CONTACTED','QUALIFIED','PROPOSAL_SENT','NEGOTIATION','WON','LOST'];

@Component({
 selector:'crm-contact-views',standalone:true,imports:[FormsModule,MatButtonModule],changeDetection:ChangeDetectionStrategy.OnPush,
 styles:[`
  :host{display:block;margin:0 0 .8rem}
  form,.views{display:flex;flex-wrap:wrap;align-items:end;gap:.45rem}
  .filters label{flex:1 1 8rem}
  .views{margin-top:.45rem}
  .views label{min-width:min(100%,12rem)}
  .filters input,.filters select,.views input,.views select{height:2.4rem}
  .views small{color:var(--muted)}
  .status:empty{display:none}
 `],
 template:`
  <section aria-label="Directory filters and saved views">
   <form class="filters" (ngSubmit)="apply()">
    <label>Name or company<input type="search" name="query" [(ngModel)]="draft.query" maxlength="80"></label>
    <label>Tag<input name="tag" [(ngModel)]="draft.tag" maxlength="40"></label>
    @if(kind()==='leads'){
     <label>Stage<select name="stage" [(ngModel)]="draft.stage"><option value="">Any stage</option>@for(stage of stages;track stage){<option [value]="stage">{{label(stage)}}</option>}</select></label>
    } @else {<label>Segment<input name="segment" [(ngModel)]="draft.segment" maxlength="80"></label>}
    <button mat-button type="submit">Apply filters</button>
    <button mat-button type="button" (click)="reset()">Reset</button>
   </form>
   <div class="views">
    <label>My saved views<select name="views" [(ngModel)]="selected" (ngModelChange)="choose($event)">
     <option value="">Choose a view</option>
     @for(view of views();track view.id){<option [value]="view.id">{{view.name}}</option>}
    </select></label>
    @if(editable()){<button mat-button type="button" (click)="remove()" [disabled]="saving()||!selected">Delete view</button>
    <form (ngSubmit)="save()">
     <label>New view name<input name="viewName" [(ngModel)]="name" maxlength="80" required></label>
     <button mat-button type="submit" [disabled]="saving()">Save current filters</button>
    </form>}
   </div>
   @if(error()){<p class="error" role="alert">{{error()}}</p>}
   <p class="status" role="status">{{status()}}</p>
  </section>
 `
})
export class ContactViewsComponent {
 readonly token=input.required<string>();
 readonly editable=input(true);
 readonly kind=input.required<'leads'|'customers'>();
 readonly filterChange=output<ContactFilter>();
 readonly views=signal<Saved[]>([]);
 readonly error=signal('');
 readonly status=signal('');
 readonly saving=signal(false);
 readonly stages=stages;
 draft:ContactFilter={};selected='';name='';
 private readonly http=inject(HttpClient);
 private readonly destroyRef=inject(DestroyRef);
 private scope=0;

 constructor(){effect(()=>{
  if(this.token()&&this.kind())untracked(()=>{
   this.scope++;this.views.set([]);this.error.set('');this.status.set('');this.saving.set(false);
   this.selected='';this.name='';this.draft={};this.load();
  });
 });}
 label(value:string){return value.toLowerCase().split('_').map(p=>p[0].toUpperCase()+p.slice(1)).join(' ');}
 private endpoint(){return '/api/'+this.kind()+'/views';}
 private headers(){return new HttpHeaders({Authorization:'Bearer '+this.token()});}
 private clean():ContactFilter {
  return Object.fromEntries(Object.entries(this.draft).filter(([key,value])=>
   typeof value==='string'&&value.trim()&&(key!=='stage'||this.kind()==='leads')&&(key!=='segment'||this.kind()==='customers')
  ).map(([key,value])=>[key,(value as string).trim()]));
 }
 apply(){this.filterChange.emit(this.clean());}
 reset(){this.draft={};this.selected='';this.filterChange.emit({});}
 choose(value:string){
  const view=this.views().find(item=>String(item.id)===value);
  if(view){this.draft={...view.filter};this.apply();}
 }
 private load(){
  const scope=this.scope;
  this.http.get<Saved[]>(this.endpoint(),{headers:this.headers()}).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
   next:values=>{if(scope===this.scope)this.views.set(values);},
   error:()=>{if(scope===this.scope)this.error.set('Unable to load saved views. Filtering is still available.');}
  });
 }
 save(){
  if(this.saving()||!this.name.trim())return;
  const scope=this.scope;this.saving.set(true);this.error.set('');
  this.http.post<Saved>(this.endpoint(),{name:this.name.trim(),...this.clean()},{headers:this.headers()})
    .pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
     next:value=>{if(scope!==this.scope)return;this.views.update(items=>[...items,value].sort((a,b)=>a.name.localeCompare(b.name)));
      this.saving.set(false);this.name='';this.status.set('View saved to your account.');},
     error:error=>{if(scope!==this.scope)return;this.saving.set(false);this.error.set(error.status===409?'That view name already exists, or the limit is reached.':'Unable to save this view.');}
    });
 }
 remove(){
  const id=this.selected;
  if(!id||this.saving())return;
  const scope=this.scope;this.saving.set(true);this.error.set('');
  this.http.delete(this.endpoint()+'/'+encodeURIComponent(id),{headers:this.headers()}).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
   next:()=>{if(scope!==this.scope)return;this.views.update(items=>items.filter(item=>String(item.id)!==id));
    this.selected='';this.saving.set(false);this.status.set('Saved view deleted; current filters are unchanged.');},
   error:()=>{if(scope!==this.scope)return;this.saving.set(false);this.error.set('Unable to delete this saved view.');}
  });
 }
}
