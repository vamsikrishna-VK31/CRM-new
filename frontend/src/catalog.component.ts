import {A11yModule} from '@angular/cdk/a11y';
import {Component, inject, input, signal, effect, untracked, output, DestroyRef} from '@angular/core';
import {HttpClient,HttpHeaders} from '@angular/common/http';
import {FormsModule} from '@angular/forms';
import {CurrencyPipe,DatePipe,DecimalPipe} from '@angular/common';
import {MatButtonModule} from '@angular/material/button';
import {takeUntilDestroyed} from '@angular/core/rxjs-interop';
import {Subscription} from 'rxjs';
type Product={id?:number;version?:number;sku:string;name:string;barcode:string;category:string;brand:string;imageUrl:string;unitPrice:number;unitCost:number;taxRate:number;reorderLevel:number;active:boolean;stockQuantity?:number;stockStatus?:string};
type Movement={id:number;productId:number;warehouse:string;quantity:number;reference:string;recordedAt:string;recordedBy:string};
type PriceChange={id:number;productVersion:number;previousPrice:number;newPrice:number;previousCost:number;newCost:number;previousTax:number;newTax:number;recordedAt:string;recordedBy:string};
type Page<T>={content:T[];totalElements:number};
type StockFilter='ALL'|'IN_STOCK'|'LOW_STOCK'|'OUT_OF_STOCK'|'INACTIVE';
type CatalogFilter={q:string;category:string;brand:string;stock:StockFilter};
const DEFAULT_FILTER:CatalogFilter={q:'',category:'',brand:'',stock:'ALL'};
@Component({selector:'crm-catalog',imports:[FormsModule,MatButtonModule,A11yModule,CurrencyPipe,DatePipe,DecimalPipe],styles:[`
.catalog-search{display:flex;flex-wrap:wrap;align-items:end;gap:.65rem;margin-bottom:.8rem}
.catalog-search label{display:grid;gap:.25rem;min-width:0;flex:1 1 9rem;font-size:.78rem}
.catalog-search label:first-child{flex-basis:14rem}
.catalog-search input,.catalog-search select{width:100%;min-height:40px;border:1px solid var(--line);background:var(--surface);color:var(--ink);border-radius:.45rem;padding:.35rem .55rem}
`],template:`
<article class="panel">
<div class="table-toolbar"><div><h2>{{inventory()?'Stock movement history':'Product catalog'}}</h2><small>{{total()}} records</small>
@if(inventory()&&productFilterId()!==null){<div class="catalog-applied-filter"><span>Product ID {{productFilterId()}}</span><button mat-button type="button" (click)="clearProductFilter.emit()">Show all movements</button></div>}</div><div><button mat-button (click)="load()" [disabled]="loading()||busy()">Refresh</button>@if(inventory()&&editable()){<button mat-flat-button (click)="openMovement(false)">Stock movement</button><button mat-button (click)="openMovement(true)">Transfer</button>}@else if(!inventory()&&editable()){<button mat-flat-button (click)="openProduct()">+ Product</button>}</div></div>
@if(!inventory()){
<form class="catalog-search" (ngSubmit)="applyCatalogFilters()">
 <label>Search products<input name="catalogSearch" type="search" maxlength="180" placeholder="Product name, SKU, or barcode" [(ngModel)]="catalogDraft.q"></label>
 <label>Category filter<input name="catalogCategory" maxlength="255" placeholder="Exact category" [(ngModel)]="catalogDraft.category"></label>
 <label>Brand filter<input name="catalogBrand" maxlength="255" placeholder="Exact brand" [(ngModel)]="catalogDraft.brand"></label>
 <label>Stock status<select name="catalogStock" aria-label="Stock status" [(ngModel)]="catalogDraft.stock">
  <option value="ALL">All products</option><option value="IN_STOCK">In stock</option><option value="LOW_STOCK">Low stock</option>
  <option value="OUT_OF_STOCK">Out of stock</option><option value="INACTIVE">Inactive</option>
 </select></label>
 <button mat-button type="submit" [disabled]="loading()||busy()">Apply catalog filters</button>
 @if(hasCatalogFilters()){<button mat-button type="button" [disabled]="loading()||busy()" (click)="clearCatalogFilters()">Clear catalog filters</button>}
</form>
}
@if(error()){<p class="error alert" role="alert">{{error()}}</p>}
@if(loading()){<div class="empty" role="status">Loading records…</div>}@else if(total()===0){<div class="empty">{{!inventory()&&hasCatalogFilters()?'No products match these filters.':'No records available.'}}</div>}@else{
<div class="table-scroll" tabindex="0" aria-label="Scrollable records">@if(inventory()){<table><thead><tr><th>Product ID</th><th>Warehouse</th><th>Quantity</th><th>Reference</th><th>Recorded at</th><th>Recorded by</th></tr></thead><tbody>@for(m of movements();track m.id){<tr><td>{{m.productId}}</td><td>{{m.warehouse}}</td><td>{{m.quantity>0?'+':''}}{{m.quantity}}</td><td>{{m.reference}}</td><td>{{m.recordedAt}}</td><td>{{m.recordedBy}}</td></tr>}</tbody></table>}@else{<table><thead><tr><th>SKU</th><th>Product</th><th>Category</th><th>Brand</th><th>Price</th><th>Stock</th><th>Status</th><th>Actions</th></tr></thead><tbody>@for(p of products();track p.id){<tr><td>{{p.sku}}</td><td><b>{{p.name}}</b></td><td>{{p.category||'—'}}</td><td>{{p.brand||'—'}}</td><td>{{p.unitPrice|currency:'INR'}}</td><td>{{p.stockQuantity}}</td><td><span class="status">{{p.active?p.stockStatus:'INACTIVE'}}</span></td><td>@if(editable()){<button mat-button (click)="openProduct(p)">Edit</button>
@if(p.active&&stockAccess()){<button mat-button type="button" (click)="adjust(p)">Add stock</button>}
<button mat-button type="button" [disabled]="busy()" [style.color]="p.active?'#b42318':null" (click)="changeStatus(p)">{{p.active?'Delete':'Restore'}}</button>
<button mat-button type="button" [attr.aria-label]="'Price history for ' + p.name" (click)="openHistory(p)">Price history</button>}@else{<span class="muted">View only</span>}</td></tr>}</tbody></table>}</div>}
<div class="pager"><button mat-button [disabled]="page()===0||loading()||busy()" (click)="move(-1)">Previous</button><span>Page {{page()+1}}</span><button mat-button [disabled]="(page()+1)*25>=total()||loading()||busy()" (click)="move(1)">Next</button></div>
</article>
@if(historyProduct(); as selected){
<div class="modal-backdrop"><section class="panel modal" role="dialog" aria-modal="true"
 aria-labelledby="price-history-heading" cdkTrapFocus [cdkTrapFocusAutoCapture]="true" (keydown.escape)="closeHistory()">
 <div class="table-toolbar"><div><h2 id="price-history-heading">Price history for {{selected.name}}</h2>
 <small>Catalog edits only. Previously quoted or posted prices do not change.</small></div>
 <button mat-button type="button" cdkFocusInitial (click)="closeHistory()">Close price history</button></div>
 @if(historyLoading()){<p role="status">Loading price history…</p>}
 @else if(historyError()){<p class="error" role="alert">{{historyError()}}</p>}
 @else if(!historyRows().length){<p>No price, cost, or tax edits have been recorded for this product.</p>}
 @else{
 <div class="table-scroll" tabindex="0" aria-label="Scrollable price history">
 <table><thead><tr><th scope="col">Recorded (IST)</th><th scope="col">Changed by</th><th scope="col">Selling price</th>
 <th scope="col">Unit cost</th><th scope="col">Tax</th></tr></thead><tbody>
 @for(row of historyRows();track row.id){
 <tr><td>{{row.recordedAt|date:'dd MMM yyyy, HH:mm:ss':'+0530'}}</td><td>{{row.recordedBy}}</td>
 <td>{{row.previousPrice|currency:'INR'}} → {{row.newPrice|currency:'INR'}}</td>
 <td>{{row.previousCost|currency:'INR'}} → {{row.newCost|currency:'INR'}}</td>
 <td>{{row.previousTax|number:'1.0-2'}}% → {{row.newTax|number:'1.0-2'}}%</td></tr>
 }
 </tbody></table></div>
 }
 @if(historyCount()>25){<nav class="pager" aria-label="Price history pages">
 <button mat-button type="button" [disabled]="historyPage()===0||historyLoading()" (click)="loadHistory(historyPage()-1)">Previous</button>
 <span>Page {{historyPage()+1}}</span>
 <button mat-button type="button" [disabled]="(historyPage()+1)*25>=historyCount()||historyLoading()" (click)="loadHistory(historyPage()+1)">Next</button>
 </nav>}
 </section></div>
}

@if(mode()){<div class="modal-backdrop"><section class="panel modal" role="dialog" aria-modal="true" aria-label="Catalog editor" cdkTrapFocus [cdkTrapFocusAutoCapture]="true" (keydown.escape)="close()"><div class="table-toolbar"><h2>{{mode()==='product'?'Product details':mode()==='transfer'?'Warehouse transfer':'Stock movement'}}</h2><button mat-button (click)="close()" [disabled]="busy()">Close</button></div>
<form (ngSubmit)="save()">
@if(mode()==='product'&&stockAccess()){
 <p>Current stock: <strong>{{draft.stockQuantity??0}}</strong> · Use Save &amp; add stock to enter a quantity and warehouse.</p>
}
@if(mode()==='movement'&&chosen){
 <p><strong>{{chosen.name}}</strong> · SKU {{chosen.sku}} · Current stock: {{chosen.stockQuantity??0}}</p>
 <p>Enter the quantity to add or remove. Saving records a separate stock movement.</p>
}<div class="fields">
@if(mode()==='product'){
<label>SKU<input name="sku" [(ngModel)]="draft.sku" required maxlength="80"></label><label>Name<input name="name" [(ngModel)]="draft.name" required maxlength="180"></label><label>Barcode<input name="barcode" [(ngModel)]="draft.barcode" maxlength="80"></label><label>Category<input name="category" [(ngModel)]="draft.category"></label><label>Brand<input name="brand" [(ngModel)]="draft.brand"></label><label>Image URL (optional)<input name="imageUrl" [(ngModel)]="draft.imageUrl"></label><label>Unit price<input name="unitPrice" type="number" min="0" step="0.01" required [(ngModel)]="draft.unitPrice"></label><label>Unit cost<input name="unitCost" type="number" min="0" step="0.01" required [(ngModel)]="draft.unitCost"></label><label>Tax rate (%)<input name="taxRate" type="number" min="0" max="100" step="0.01" required [(ngModel)]="draft.taxRate"></label><label>Reorder level (low stock alert)<input name="reorderLevel" type="number" min="0" step="1" required [(ngModel)]="draft.reorderLevel"></label><label>Active<input name="active" type="checkbox" [(ngModel)]="draft.active"></label>
}@else{
<label>Product ID<input name="productId" [readonly]="!!chosen" type="number" min="1" step="1" required [(ngModel)]="stock.productId"></label><label>Quantity<input name="quantity" type="number" min="1" max="1000000000" step="1" required [(ngModel)]="stock.quantity"></label>
@if(mode()==='transfer'){<label>From warehouse<input name="from" required maxlength="80" [(ngModel)]="stock.fromWarehouse"></label><label>To warehouse<input name="to" required maxlength="80" [(ngModel)]="stock.toWarehouse"></label>}@else{<label>Warehouse<input name="warehouse" required maxlength="80" [(ngModel)]="stock.warehouse"></label><label>Direction<select name="direction" [(ngModel)]="stock.direction"><option value="IN">Stock in</option><option value="OUT">Stock out</option></select></label>}
<label>Reference<input name="reference" required maxlength="180" [(ngModel)]="stock.reference"></label>
}</div>@if(error()){<p class="error" role="alert">{{error()}}</p>}<div class="form-actions"><button mat-button type="button" (click)="close()" [disabled]="busy()">Cancel</button>@if(mode()==='product'&&stockAccess()&&draft.active){
 <button mat-button type="button" [disabled]="busy()" (click)="save(true)">Save &amp; add stock</button>
}
<button mat-flat-button type="submit" [disabled]="busy()">{{busy()?'Saving…':'Save'}}</button></div></form></section></div>}
`})
export class CatalogComponent {
 token=input.required<string>();inventory=input(false);editable=input(true);stockAccess=input(false);productFilterId=input<number|null>(null);clearProductFilter=output<void>();
 private http=inject(HttpClient);private destroy=inject(DestroyRef);private listRequest?:Subscription;
 products=signal<Product[]>([]);movements=signal<Movement[]>([]);page=signal(0);total=signal(0);loading=signal(false);busy=signal(false);error=signal('');mode=signal<''|'product'|'movement'|'transfer'>('');
 historyProduct=signal<Product|null>(null);historyRows=signal<PriceChange[]>([]);historyPage=signal(0);
 historyCount=signal(0);historyLoading=signal(false);historyError=signal('');
 private historyRequest?:Subscription;
 draft=this.blank();stock=this.blankStock();
 catalogDraft:CatalogFilter={...DEFAULT_FILTER};
 private readonly catalogFilter=signal<CatalogFilter>({...DEFAULT_FILTER});
 hasCatalogFilters(){const f=this.catalogFilter();return Boolean(f.q||f.category||f.brand||f.stock!=='ALL')}
 applyCatalogFilters(){
  const {q,category,brand,stock}=this.catalogDraft;
  this.catalogFilter.set({q:q.trim(),category:category.trim(),brand:brand.trim(),stock});
  this.page.set(0);this.load();
 }
 clearCatalogFilters(){this.catalogDraft={...DEFAULT_FILTER};this.applyCatalogFilters()}

 private blank():Product{return {sku:'',name:'',barcode:'',category:'',brand:'',imageUrl:'',unitPrice:0,unitCost:0,taxRate:0,reorderLevel:0,active:true}}
 private blankStock(){return {productId:0,quantity:1,warehouse:'',fromWarehouse:'',toWarehouse:'',direction:'IN',reference:''}}
 private headers(){return new HttpHeaders({Authorization:'Bearer '+this.token()})}
 constructor(){effect(()=>{this.productFilterId();this.inventory();untracked(()=>{this.page.set(0);this.load();});});}
 load(){
  this.listRequest?.unsubscribe();this.loading.set(true);this.error.set('');
  const inventory=this.inventory(),productId=this.productFilterId();
  const params:Record<string,string|number>={page:this.page(),size:25};
  if(inventory&&productId!==null)params['productId']=productId;
  if(!inventory&&this.hasCatalogFilters())Object.assign(params,this.catalogFilter());
  this.listRequest=this.http.get<Page<Product|Movement>>('/api/'+(inventory?'inventory':'products'),{headers:this.headers(),params})
   .pipe(takeUntilDestroyed(this.destroy)).subscribe({
    next:r=>{if(inventory)this.movements.set(r.content as Movement[]);else this.products.set(r.content as Product[]);this.total.set(r.totalElements);this.loading.set(false)},
    error:()=>{this.loading.set(false);this.error.set('Unable to load records.')}
   });
 }
 move(n:number){this.page.update(v=>Math.max(0,v+n));this.load()}
 openHistory(product:Product){
  if(!this.editable()||product.id===undefined)return;
  this.historyRows.set([]);this.historyCount.set(0);this.historyProduct.set(product);this.loadHistory(0);
 }
 loadHistory(page:number){
  const id=this.historyProduct()?.id;
  if(id===undefined)return;
  this.historyRequest?.unsubscribe();this.historyLoading.set(true);this.historyError.set('');this.historyPage.set(page);
  this.historyRequest=this.http.get<Page<PriceChange>>('/api/products/'+id+'/price-history',
   {headers:this.headers(),params:{page,size:25}}).pipe(takeUntilDestroyed(this.destroy)).subscribe({
    next:r=>{this.historyRows.set(r.content);this.historyCount.set(r.totalElements);this.historyLoading.set(false)},
    error:()=>{this.historyError.set('Unable to load price history.');this.historyLoading.set(false)}
   });
 }
 closeHistory(){this.historyRequest?.unsubscribe();this.historyProduct.set(null);this.historyLoading.set(false)}
 openProduct(p?:Product){this.draft=p?{...p}:this.blank();this.error.set('');this.mode.set('product')}
 chosen?:Product;
 changeStatus(p:Product){
  if(!p.id||!this.editable()||this.busy())return;
  const message=p.active
   ? 'Delete '+p.name+' from active products? It will be hidden from the shop. Stock and history are kept. Restore it using the Inactive filter.'
   : 'Restore '+p.name+'? Previously published items will be visible in the shop again.';
  if(!window.confirm(message))return;
  this.openProduct(p);
  this.draft.active=!p.active;
  this.save();
 }
 adjust(p:Product){
  if(!this.stockAccess()||!p.id||!p.active)return;
  this.openMovement(false);
  this.chosen=p;
  this.stock.productId=p.id;
  this.stock.reference='Stock · '+p.id+' · '+Date.now();
 }
 openMovement(transfer:boolean){this.chosen=undefined;this.stock=this.blankStock();this.error.set('');this.mode.set(transfer?'transfer':'movement')}
 close(){if(!this.busy()){this.mode.set('');this.error.set('')}}
 save(addStock=false){if(this.busy())return;this.busy.set(true);this.error.set('');const options={headers:this.headers()};let request;
 if(this.mode()==='product'){const {stockQuantity,stockStatus,id,...body}=this.draft;request=id?this.http.put('/api/products/'+id,body,options):this.http.post('/api/products',body,options)}
 else if(this.mode()==='transfer'){const {productId,quantity,fromWarehouse,toWarehouse,reference}=this.stock;request=this.http.post('/api/inventory/transfers',{productId,quantity,fromWarehouse,toWarehouse,reference},options)}
 else {const {productId,quantity,warehouse,direction,reference}=this.stock;request=this.http.post('/api/inventory/movements',{productId,quantity,warehouse,direction,reference},options)}
 request.subscribe({next:(result:unknown)=>{this.busy.set(false);this.mode.set('');this.page.set(0);this.load();if(addStock)this.adjust({...this.draft,id:this.draft.id??(result as Product).id})},error:e=>{this.busy.set(false);this.error.set(e.status===409?'Conflict: check stock, product version or active status.':'Unable to save. Check the entered values.')}})
 }
}
