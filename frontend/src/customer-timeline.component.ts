import {ChangeDetectionStrategy, Component, DestroyRef, effect, inject, input, signal, untracked} from '@angular/core';
import {HttpClient, HttpHeaders} from '@angular/common/http';
import {DatePipe} from '@angular/common';
import {MatButtonModule} from '@angular/material/button';
import {takeUntilDestroyed} from '@angular/core/rxjs-interop';

type Entry = {id:number;type:'PURCHASE'|'PAYMENT'|'CREDIT';reference:string;saleId:number;at:string;amount:number};
type Timeline = {entries:Entry[];page:number;size:number;hasNext:boolean};

@Component({
  selector:'crm-customer-timeline',standalone:true,imports:[DatePipe,MatButtonModule],
  changeDetection:ChangeDetectionStrategy.OnPush,
  styles:[`
    .timeline{list-style:none;margin:0;padding:0;display:grid;gap:.6rem}
    .timeline li{display:flex;justify-content:space-between;gap:.7rem;align-items:center;padding:.75rem;border:1px solid var(--line);border-radius:.7rem;background:var(--canvas)}
    .timeline p{margin:.18rem 0 0;overflow-wrap:anywhere}
    .timeline small,.quiet{color:var(--muted);font-size:.78rem}
    .timeline strong{font-size:.88rem}
    .pager{margin-top:.5rem}
  `],
  template:`
    <section aria-label="Customer purchases, payments and return credits" [attr.aria-busy]="loading()">
      @if(error()){<p class="error" role="alert">{{error()}}</p>}
      @if(loading()){<p class="quiet" role="status">Loading customer activity…</p>}
      @if(data();as timeline){
        @if(timeline.entries.length){
          <ol class="timeline">
            @for(item of timeline.entries;track item.type+'-'+item.id){
              <li>
                <div><strong>{{item.type==='PURCHASE'?'Purchase':item.type==='PAYMENT'?'Payment':'Return credit'}}</strong>
                  <p>{{item.reference}}</p>
                  @if(item.type==='CREDIT'){<small>Balance adjustment, not a refund.</small>}<small><time [attr.datetime]="item.at">{{item.at | date:'d MMM yyyy, h:mm a':'+0530'}} IST</time></small>
                </div>
                <strong>{{money.format(item.amount)}}</strong>
              </li>
            }
          </ol>
          <div class="pager"><button mat-button type="button" (click)="load(timeline.page-1)" [disabled]="!timeline.page||loading()">Previous</button>
            <span>Page {{timeline.page+1}}</span><button mat-button type="button" (click)="load(timeline.page+1)" [disabled]="!timeline.hasNext||loading()">Next</button></div>
        } @else {<p>No posted purchases, payments or credits for this customer yet.</p>}
      }
    </section>
  `
})
export class CustomerTimelineComponent {
  readonly token=input.required<string>();
  readonly customerId=input.required<number>();
  readonly data=signal<Timeline|null>(null);
  readonly loading=signal(false);
  readonly error=signal('');
  readonly money=new Intl.NumberFormat('en-IN',{style:'currency',currency:'INR'});
  private readonly http=inject(HttpClient);
  private readonly destroyRef=inject(DestroyRef);
  private epoch=0;

  constructor(){
    effect(()=>{
      const customerId=this.customerId();
      const token=this.token();
      untracked(()=>{
        this.data.set(null);
        if(customerId&&token)this.load(0);
      });
    });
  }

  load(page:number):void{
    if(page<0)return;
    const epoch=++this.epoch;
    const headers=new HttpHeaders({Authorization:'Bearer '+this.token()});
    this.loading.set(true);this.error.set('');
    this.http.get<Timeline>('/api/customers/'+this.customerId()+'/timeline?page='+page,{headers})
      .pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next:value=>{if(epoch!==this.epoch)return;this.data.set(value);this.loading.set(false);},
        error:()=>{if(epoch!==this.epoch)return;this.loading.set(false);this.error.set('Unable to load this customer’s activity.');}
      });
  }
}
