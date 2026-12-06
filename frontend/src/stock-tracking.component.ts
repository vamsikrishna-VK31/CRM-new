import { DatePipe, DecimalPipe } from '@angular/common';
import { HttpClient, HttpErrorResponse, HttpHeaders, HttpParams } from '@angular/common/http';
import { Component, DestroyRef, Input, OnInit, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { finalize } from 'rxjs';

type Mode = 'NONE' | 'LOT' | 'SERIAL';
type Product = {id:number;sku:string;name:string;active:boolean;trackingMode:Mode};
type Identity = {id:number;code:string;expiryDate:string|null};
type Trace = {ledgerId:number;warehouse:string;quantity:number;reference:string;recordedAt:string};
type Count = {id:number;warehouse:string;expectedQuantity:number;countedQuantity:number;reference:string;reason:string;recordedAt:string;recordedBy:string};
type Page<T> = {content:T[];totalPages:number};
type Operation = 'IN' | 'OUT' | 'TRANSFER';

@Component({
  selector: 'crm-stock-tracking',
  imports: [FormsModule, MatButtonModule, DatePipe, DecimalPipe],
  templateUrl: './stock-tracking.component.html',
  styleUrl: './stock-tracking.component.css'
})
export class StockTrackingComponent implements OnInit {
  @Input({ required:true }) token = '';
  private http = inject(HttpClient);
  private destroy = inject(DestroyRef);
  private readonly base = '/api/inventory/tracking';

  products = signal<Product[]>([]);
  selected = signal<Product | null>(null);
  identities = signal<Identity[]>([]);
  identity = signal<Identity | null>(null);
  traces = signal<Trace[]>([]);
  counts = signal<Count[]>([]);
  expected = signal<{warehouse:string;quantity:number}|null>(null);
  notice = signal('');
  error = signal('');
  busy = signal(false);
  productPage = signal(0);
  productPages = signal(0);
  identityPage = signal(0);
  identityPages = signal(0);
  tracePage = signal(0);
  tracePages = signal(0);
  countPage = signal(0);
  countPages = signal(0);

  productId: number | null = null;
  mode: 'LOT'|'SERIAL' = 'LOT';
  code = '';
  expiryDate = '';
  warehouse = '';
  toWarehouse = '';
  operation: Operation = 'IN';
  quantity = 1;
  reference = '';
  counted: number|null = null;
  countReference = '';
  reason = '';

  ngOnInit():void { this.getProducts(0); }

  getProducts(page: number): void {
    this.http.get<Page<Product>>('/api/products', this.options(page))
      .pipe(takeUntilDestroyed(this.destroy)).subscribe({
        next: data => {
          this.products.update(current => [...new Map([...current, ...data.content].map(p => [p.id,p])).values()]);
          this.productPage.set(page); this.productPages.set(data.totalPages);
        }, error: error => this.showError(error, 'Could not load products.')
      });
  }

  chooseProduct(id: number|null): void {
    const product = this.products().find(row => row.id === id) ?? null;
    this.selected.set(product); this.identities.set([]); this.identity.set(null); this.traces.set([]); this.counts.set([]);
    this.expected.set(null); this.notice.set(''); this.error.set('');
    this.code = ''; this.expiryDate = ''; this.reference = ''; this.counted = null; this.countReference = ''; this.reason = '';
    if (product) product.trackingMode === 'NONE' ? this.getCounts(0) : this.getIdentities(0);
  }

  enable(product: Product): void {
    if (!product.active || this.busy()) return;
    this.write<{mode:Mode}>('put', this.path(product.id, '/mode'), {mode:this.mode}, data => {
      const updated = {...product,trackingMode:data.mode};
      this.products.update(rows => rows.map(row => row.id === product.id ? updated : row));
      if (this.selected()?.id !== product.id) return;
      this.selected.set(updated); this.getIdentities(0);
      this.notice.set('Tracking enabled. Register an identity before recording stock.');
    });
  }

  getIdentities(page: number): void {
    const id = this.selected()?.id;
    if (!id) return;
    this.http.get<Page<Identity>>(this.path(id, '/identities'), this.options(page)).pipe(takeUntilDestroyed(this.destroy))
      .subscribe({next:data => {
        if (this.selected()?.id !== id) return;
        this.identities.set(data.content); this.identityPage.set(page); this.identityPages.set(data.totalPages);
      },error:error => this.showError(error,'Could not load lots or serials.')});
  }

  register(product: Product): void {
    if (!this.code.trim()) return;
    this.write<Identity>('post',this.path(product.id, '/identities'), {
      code:this.code,expiryDate:product.trackingMode === 'LOT' ? this.expiryDate || null : null
    }, data => {
      if (this.selected()?.id !== product.id) return;
      this.notice.set(data.code+' registered.');
      this.code=''; this.expiryDate=''; this.getIdentities(0); this.selectIdentity(data);
    });
  }

  selectIdentity(identity: Identity): void {
    this.identity.set(identity); this.traces.set([]); this.reference=''; this.quantity=1;
    this.operation='IN'; this.toWarehouse='';
    this.getTrace(0);
  }

  getTrace(page: number): void {
    const id = this.identity()?.id;
    if (!id) return;
    this.http.get<Page<Trace>>(this.base+'/identities/'+id+'/movements',this.options(page)).pipe(takeUntilDestroyed(this.destroy))
      .subscribe({next:data => {
        if (this.identity()?.id !== id) return;
        this.traces.set(data.content); this.tracePage.set(page); this.tracePages.set(data.totalPages);
      },error:error => this.showError(error,'Could not load trace history.')});
  }

  move(product: Product, identity: Identity): void {
    if (!this.warehouse.trim() || !this.reference.trim()) return;
    this.write<Trace[]>('post',this.base+'/identities/'+identity.id+'/movements',{
      operation:this.operation, warehouse:this.warehouse,
      toWarehouse:this.operation==='TRANSFER' ? this.toWarehouse : null,
      quantity:product.trackingMode==='SERIAL' ? 1 : this.quantity, reference:this.reference
    }, () => {
      if (this.identity()?.id !== identity.id) return;
      this.notice.set('Tracked stock movement recorded.');
      this.reference=''; this.getTrace(0);
    });
  }

  getBalance(product: Product): void {
    if (!this.warehouse.trim()) return;
    this.expected.set(null); this.counted=null;
    this.http.get<{warehouse:string;quantity:number}>(this.path(product.id, '/balance'), {
      headers:this.headers(),params:new HttpParams().set('warehouse',this.warehouse)
    }).pipe(takeUntilDestroyed(this.destroy)).subscribe({
      next:row => {if (this.selected()?.id === product.id && this.warehouse.trim().toUpperCase() === row.warehouse) this.expected.set(row);},
      error:error => this.showError(error,'Could not check the current warehouse balance.')
    });
  }

  getCounts(page: number): void {
    const id = this.selected()?.id;
    if (!id) return;
    this.http.get<Page<Count>>(this.path(id, '/counts'),this.options(page)).pipe(takeUntilDestroyed(this.destroy))
      .subscribe({next:data => {
        if (this.selected()?.id !== id) return;
        this.counts.set(data.content); this.countPage.set(page); this.countPages.set(data.totalPages);
      },error:error => this.showError(error,'Could not load stock count history.')});
  }

  saveCount(product: Product): void {
    const before=this.expected();
    if (!before || this.counted==null || !Number.isSafeInteger(this.counted) || this.counted<0 || !this.countReference.trim() || !this.reason.trim()) return;
    this.write<Count>('post',this.path(product.id,'/counts'),{
      warehouse:before.warehouse,expectedQuantity:before.quantity,countedQuantity:this.counted,reference:this.countReference,reason:this.reason
    },data => {
      if (this.selected()?.id !== product.id) return;
      this.notice.set('Count recorded for '+data.warehouse+'. On hand: '+data.countedQuantity+'.');
      this.expected.set(null); this.counted=null; this.countReference=''; this.reason=''; this.getCounts(0);
    });
  }

  private path(id:number,leaf:string):string { return this.base+'/products/'+id+leaf; }
  private headers():HttpHeaders { return new HttpHeaders({Authorization:'Bearer '+this.token}); }
  private options(page:number) { return {headers:this.headers(),params:new HttpParams().set('page',page).set('size',25)}; }
  private write<T>(method:'post'|'put',url:string,body:unknown,next:(data:T)=>void):void {
    if (this.busy()) return;
    this.busy.set(true); this.notice.set(''); this.error.set('');
    this.http.request<T>(method.toUpperCase(),url,{body,headers:this.headers()}).pipe(takeUntilDestroyed(this.destroy),finalize(()=>this.busy.set(false)))
      .subscribe({next,error:error=>this.showError(error,'Could not save the stock operation.')});
  }
  private showError(error:HttpErrorResponse,fallback:string):void {
    const detail = error.error?.detail ?? error.error?.message;
    this.error.set(typeof detail==='string' && detail.length<400 ? detail : fallback);
  }
}
