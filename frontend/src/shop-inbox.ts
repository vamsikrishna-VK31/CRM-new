import {Component, OnInit, input, signal} from '@angular/core';

type Product = {id:number,name:string,active:boolean};
type Order = {id:string,customerName:string,phone:string,placedAt:string,snapshot:string};
@Component({
 selector:'shop-inbox',
 styles:[`
 section{padding:20px;border:1px solid #8997a755;border-radius:18px;margin-bottom:20px}
 article{padding:16px 0;border-top:1px solid #8997a755;overflow-wrap:anywhere}
 button,input{padding:9px;margin:4px;border:1px solid #829199;border-radius:8px}
 button{background:#155e54;color:white;cursor:pointer}button:disabled{opacity:.55}
 a{color:inherit} summary{cursor:pointer;padding:12px 0}
 `],
 template:`
 <section><h2>Online orders</h2>
 <a href="/shop/index.html" target="_blank" rel="noopener">Open customer shop ↗</a>
 <details><summary>Choose products for the shop ({{published().length}} listed)</summary>
 <input #term placeholder="Product name" aria-label="Search products" (keyup.enter)="search(term.value)">
 <button (click)="search(term.value)">Search</button>
 @for(p of products();track p.id){
 <div>{{p.name}} · #{{p.id}}
 <button [disabled]="!p.active&&!published().includes(p.id)" (click)="toggle(p)">
 {{published().includes(p.id)?'Hide from shop':'Publish'}}</button></div>
 } @empty {<p>No matching products.</p>}
 </details>
 <button (click)="load(false)">New orders</button><button (click)="load(true)">Reviewed</button>
 <button (click)="load(reviewed,offset)">Refresh</button>
 <p role="status">{{message()}}</p>
 @for(o of orders();track o.id){
 <article><strong>{{o.customerName}}</strong> · <a [href]="'tel:'+o.phone">{{o.phone}}</a>
 <p>{{o.date}} · {{o.id}}</p>
 @for(line of o.lines;track line.item.id){
 <div>{{line.quantity}} × {{line.item.name}} · ₹{{line.item.price}} each</div>}
 <b>₹{{o.total}}</b> <button (click)="mark(o)">{{reviewed?'Reopen':'Mark reviewed'}}</button></article>
 } @empty {<p>No {{reviewed?'reviewed':'new'}} orders on this page.</p>}
 @if(offset){<button (click)="load(reviewed,offset-25)">Previous</button>}
 @if(orders().length===25){<button (click)="load(reviewed,offset+25)">Next</button>}
 </section>`
})
export class ShopInbox implements OnInit {
 token=input.required<string>();
 products=signal<Product[]>([]);
 published=signal<number[]>([]);
 orders=signal<(Order & {date:string,total:string,lines:{item:Product & {price:number},quantity:number}[]})[]>([]);
 message=signal('');
 reviewed=false;
 offset=0;
 private version=0;
 ngOnInit(){void this.load(false);void this.search('');}
 private async api(path:string,method='GET'){
  const r=await fetch('/api/'+path,{method,headers:{Authorization:'Bearer '+this.token()},cache:'no-store'});
  if(!r.ok)throw Error();
  return method==='GET'?r.json():null;
 }
 async search(q:string){
  try{
   this.published.set(await this.api('admin/shop/listings'));
   this.products.set((await this.api('products?q='+encodeURIComponent(q))).content);
  }catch{this.message.set('Unable to load products.');}
 }
 async toggle(p:Product){
  try{
   await this.api('admin/shop/listings/'+p.id+'?visible='+!this.published().includes(p.id),'PUT');
   this.published.set(await this.api('admin/shop/listings'));
  }catch{this.message.set('Could not change product visibility.');}
 }
 async load(reviewed:boolean,offset=0){
  const version=++this.version;
  this.message.set('Loading…');
  try{
   const rows:Order[]=await this.api('admin/shop/orders?reviewed='+reviewed+'&offset='+offset);
   if(version!==this.version)return;
   this.reviewed=reviewed;this.offset=offset;
   this.orders.set(rows.map(o=>{
    const lines=JSON.parse(o.snapshot);
    const total=lines.reduce((n:number,l:{quantity:number,item:{price:number}})=>n+l.quantity*Math.round(l.item.price*100),0);
    return {...o,lines,total:(total/100).toFixed(2),date:new Date(o.placedAt).toLocaleString()};
   }));
   this.message.set(reviewed?'Reviewed orders':'New orders');
  }catch{if(version===this.version)this.message.set('Unable to load orders. Try refreshing.');}
 }
 async mark(o:Order){
  try{
   await this.api('admin/shop/orders/'+o.id+'?reviewed='+!this.reviewed,'PUT');
   await this.load(this.reviewed);
  }catch{this.message.set('Unable to update order.');}
 }
}
