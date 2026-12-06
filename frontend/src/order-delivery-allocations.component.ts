import {HttpClient, HttpHeaders} from '@angular/common/http';
import {ChangeDetectionStrategy, Component, DestroyRef, Input, OnChanges, Output, EventEmitter, inject, signal} from '@angular/core';
import {takeUntilDestroyed} from '@angular/core/rxjs-interop';
import {FormsModule} from '@angular/forms';
import {MatButtonModule} from '@angular/material/button';
import {Subscription, forkJoin} from 'rxjs';

type Mode='NONE'|'LOT'|'SERIAL';
export type DeliveryAllocation={lineId:number;identityId:number;quantity:number};
export type AllocationLine={id:number;productId:number;productName:string;quantity:number;trackingMode?:Mode};
type Option={identityId:number;code:string;availableQuantity:number;expiryDate:string|null};
type Choices={content:Option[];totalPages:number};
type Selection={key:number;identity:Option|null;quantity:number|null};
type TrackedLine={line:AllocationLine;mode:Mode;rows:Selection[];options:Option[];page:number;lastPage:boolean;loading:boolean;error:boolean};

@Component({
 selector:'crm-order-delivery-allocations',
 changeDetection:ChangeDetectionStrategy.OnPush,
 imports:[FormsModule,MatButtonModule],
 styles:[`
 :host{display:block}
 .allocation-section{margin:.65rem 0;padding:.65rem;border:1px solid var(--line);border-radius:.5rem;min-width:0}
 .allocation-row{display:grid;grid-template-columns:minmax(0,1fr) minmax(4rem,7rem) auto;gap:.55rem;align-items:end;margin:.55rem 0}
 .allocation-row label{min-width:0;display:grid;gap:.25rem}
 .allocation-pages{display:flex;justify-content:flex-start;align-items:center;flex-wrap:wrap;gap:.2rem}
 @media(max-width:560px){.allocation-row{grid-template-columns:minmax(0,1fr) minmax(4rem,6rem)}.allocation-row button{grid-column:1/-1;justify-self:start}}
 `],
 template:`
 @if(loading()){<p role="status">Checking whether any products need lot or serial allocation…</p>}
 @if(error()){<p class="error" role="alert">Unable to verify tracking requirements. <button type="button" mat-button (click)="load()">Retry</button></p>}
 @for(group of groups();track group.line.id){
  <fieldset class="allocation-section">
   <legend>{{group.line.productName}} · {{group.mode==='LOT'?'Lot':'Serial'}}</legend>
   <p>{{allocated(group)}} of {{group.line.quantity}} units selected. Only identities available in the selected warehouse can be used.</p>
   @if(group.error){<p class="error" role="alert">Could not load identities. <button type="button" mat-button (click)="choices(group.line.id,group.page)">Retry</button></p>}
   @if(group.loading){<p role="status">Loading stock identities…</p>}
   @else if(!group.error&&!group.options.length){<p>No available identities on this page.</p>}
   @for(row of group.rows;track row.key){
    <div class="allocation-row">
     <label><span>{{group.mode==='LOT'?'Lot':'Serial'}} {{row.key}}</span>
      <select [attr.aria-label]="group.line.productName+' identity '+row.key" [ngModelOptions]="{standalone:true}" [ngModel]="row.identity?.identityId??null" (ngModelChange)="select(group.line.id,row.key,$event)">
       <option [ngValue]="null">Select an identity</option>
       @for(opt of visible(group,row);track opt.identityId){
        <option [ngValue]="opt.identityId">{{opt.code}} · {{opt.availableQuantity}} available@if(opt.expiryDate){ · {{opt.expiryDate}}}</option>
       }
      </select>
     </label>
     <label>Units
      <input type="number" step="1" [attr.aria-label]="group.line.productName+' units '+row.key"
       [min]="1" [max]="Math.min(group.line.quantity,row.identity?.availableQuantity??group.line.quantity)" [readOnly]="group.mode==='SERIAL'"
       [ngModelOptions]="{standalone:true}" [ngModel]="row.quantity" (ngModelChange)="quantity(group.line.id,row.key,$event)">
     </label>
     <button type="button" mat-button (click)="remove(group.line.id,row.key)" [disabled]="group.rows.length<2">Remove</button>
    </div>
   }
   <div class="allocation-pages">
    <button type="button" mat-button (click)="choices(group.line.id,group.page-1)" [disabled]="group.loading||group.page===0">Previous identity page</button>
    <span>Page {{group.page+1}}</span>
    <button type="button" mat-button (click)="choices(group.line.id,group.page+1)" [disabled]="group.loading||group.lastPage">Next identity page</button>
    <button type="button" mat-button (click)="add(group.line.id)" [disabled]="group.rows.length>=group.line.quantity||countRows()>=1000">Add {{group.mode==='LOT'?'lot':'serial'}}</button>
   </div>
  </fieldset>
 }
 `,
})
export class OrderDeliveryAllocationsComponent implements OnChanges {
 @Input({required:true}) token='';
 @Input() orderId=0;
 @Input() directWarehouse:string|null=null;
 @Input({required:true}) lines:AllocationLine[]=[];
 @Output() checked=new EventEmitter<DeliveryAllocation[]|null>();
 private readonly http=inject(HttpClient);
 private readonly destroy=inject(DestroyRef);
 private modeRequest?:Subscription;
 private requests=new Map<number,Subscription>();
 private key=0;
 readonly loading=signal(false);
 readonly error=signal(false);
 readonly groups=signal<TrackedLine[]>([]);
 readonly Math=Math;
 private static readonly MAX_ALLOCATIONS=1000;

 ngOnChanges(){this.load();}
 load(){
  this.modeRequest?.unsubscribe();this.requests.forEach(r=>r.unsubscribe());this.requests.clear();
  this.loading.set(true);this.error.set(false);this.groups.set([]);this.checked.emit(null);
  if(!this.lines.length){this.loading.set(false);this.error.set(true);return;}
  const hdr=this.auth();
  const missing=this.lines.filter(l=>!l.trackingMode);
  if(!missing.length){this.configure(new Map(this.lines.map(l=>[l.id,l.trackingMode!])));return;}
  this.modeRequest=forkJoin(missing.map(l=>this.http.get<{trackingMode:Mode}>('/api/products/'+l.productId,{headers:hdr})))
   .pipe(takeUntilDestroyed(this.destroy)).subscribe({
    next:products=>{
     const modes=new Map(this.lines.filter(l=>l.trackingMode).map(l=>[l.id,l.trackingMode!]));
     products.forEach((p,i)=>modes.set(missing[i].id,p.trackingMode));
     this.configure(modes);
    },error:()=>{this.loading.set(false);this.error.set(true);},
   });
 }
 private configure(modes:Map<number,Mode>){
  this.loading.set(false);
  if(this.lines.some(l=>!['NONE','LOT','SERIAL'].includes(modes.get(l.id)??''))){this.error.set(true);return;}
  const groups=this.lines.flatMap(line=>{
   const mode=modes.get(line.id)!;
   return mode==='NONE'?[]:[{line,mode,rows:[this.initial(mode,line.quantity)],options:[],page:0,lastPage:true,loading:true,error:false}];
  });
  this.groups.set(groups);this.emit();
  for(const g of groups)this.choices(g.line.id,0);
 }
 private auth(){return new HttpHeaders({Authorization:'Bearer '+this.token});}
 private initial(mode:Mode,total=1):Selection{return {key:++this.key,identity:null,quantity:mode==='SERIAL'?1:total};}
 private edit(id:number,fn:(g:TrackedLine)=>TrackedLine){this.groups.update(groups=>groups.map(g=>g.line.id===id?fn(g):g));}
 choices(lineId:number,page:number){
  if(page<0)return;
  this.requests.get(lineId)?.unsubscribe();this.edit(lineId,g=>({...g,loading:true,error:false}));this.emit();
  const group=this.groups().find(g=>g.line.id===lineId);
  if(!group)return;
  const direct=this.directWarehouse;
  const endpoint=direct===null ? '/api/orders/'+this.orderId+'/allocation-options/'+lineId : '/api/sales/allocation-options/'+group.line.productId;
  const params:Record<string,string|number>=direct===null ? {page,size:25} : {page,size:25,warehouse:direct};
  this.requests.set(lineId,this.http.get<Choices|{options:Choices}>(endpoint,
   {headers:this.auth(),params}).pipe(takeUntilDestroyed(this.destroy)).subscribe({
    next:reply=>{
     const result='options' in reply?reply.options:reply;
     this.edit(lineId,g=>({...g,options:result.content,page,lastPage:page+1>=result.totalPages,loading:false,error:false}));this.emit();
    },
    error:()=>{this.edit(lineId,g=>({...g,options:[],loading:false,error:true}));this.emit();},
   }));
 }
 countRows(){return this.groups().reduce((sum,g)=>sum+g.rows.length,0);}
 private rows(id:number, fn:(g:TrackedLine)=>Selection[]){this.edit(id,g=>({...g,rows:fn(g)}));this.emit();}
 add(id:number){
  if(this.countRows()>=OrderDeliveryAllocationsComponent.MAX_ALLOCATIONS)return;
  this.rows(id,g=>g.rows.length>=g.line.quantity?g.rows:[...g.rows,this.initial(g.mode,Math.max(1,g.line.quantity-this.allocated(g)))]);
 }
 remove(id:number,key:number){this.rows(id,g=>g.rows.length<2?g.rows:g.rows.filter(r=>r.key!==key));}
 select(id:number,key:number,identityId:number|null){
  this.rows(id,g=>g.rows.map(r=>{
   if(r.key!==key)return r;
   const identity=identityId===null?null:this.visible(g,r).find(x=>x.identityId===identityId)??null;
   return {...r,identity,quantity:g.mode==='SERIAL'?1:identity?Math.min(r.quantity??1,identity.availableQuantity):r.quantity};
  }));
 }
 quantity(id:number,key:number,quantity:number|null){
  this.rows(id,g=>g.rows.map(r=>r.key===key&&g.mode==='LOT'?{...r,quantity}:r));
 }
 visible(group:TrackedLine,row:Selection):Option[]{
  const others=new Set(group.rows.filter(r=>r.key!==row.key).map(r=>r.identity?.identityId));
  const options=group.options.filter(o=>!others.has(o.identityId));
  return row.identity&&!options.some(o=>o.identityId===row.identity!.identityId)?[row.identity,...options]:options;
 }
 allocated(g:TrackedLine){return g.rows.reduce((s,row)=>s+(row.identity&&Number.isSafeInteger(row.quantity)?row.quantity!:0),0);}
 private emit(){
  if(this.loading()||this.error()){this.checked.emit(null);return;}
  const out:DeliveryAllocation[]=[];
  for(const g of this.groups()){
   if(g.loading||g.error||this.allocated(g)!==g.line.quantity){this.checked.emit(null);return;}
   const distinct=new Set<number>();
   for(const row of g.rows){
    const q=row.quantity,id=row.identity?.identityId;
    if(id===undefined||q===null||!Number.isSafeInteger(q)||q<1||q>row.identity!.availableQuantity
       ||(g.mode==='SERIAL'&&q!==1)||distinct.has(id)){this.checked.emit(null);return;}
    distinct.add(id);out.push({lineId:g.line.id,identityId:id,quantity:q});
   }
  }
  this.checked.emit(out);
 }
}
