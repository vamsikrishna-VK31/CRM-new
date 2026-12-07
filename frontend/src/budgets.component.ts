import {ChangeDetectionStrategy, Component, DestroyRef, effect, inject, input, signal, untracked} from '@angular/core';
import {HttpClient,HttpHeaders} from '@angular/common/http';
import {FormsModule} from '@angular/forms';
import {MatButtonModule} from '@angular/material/button';
import {takeUntilDestroyed} from '@angular/core/rxjs-interop';

type Row = {id:number|null;version:number|null;category:string;amount:string|null;actual:string;remaining:string|null};
type Totals = {amount:string;actual:string;remaining:string};
type Budget = {month:string;rows:Row[];totals:Totals};
function thisMonth():string {
  const parts=new Intl.DateTimeFormat('en-IN',{timeZone:'Asia/Kolkata',year:'numeric',month:'2-digit'}).formatToParts();
  return parts.find(p=>p.type==='year')!.value+'-'+parts.find(p=>p.type==='month')!.value;
}

@Component({
  selector:'crm-budgets',standalone:true,imports:[FormsModule,MatButtonModule],changeDetection:ChangeDetectionStrategy.OnPush,
  styles:[`
    .budget-toolbar{display:flex;justify-content:space-between;align-items:flex-start;gap:1rem;flex-wrap:wrap;margin-bottom:1rem}
    .budget-toolbar form{display:flex;align-items:end;gap:.6rem}
    .budget-toolbar h2{margin:0 0 .35rem}
    .budget-toolbar p,.hint{margin:0;color:var(--muted)}
    .budget-summary{display:grid;grid-template-columns:repeat(auto-fit,minmax(min(100%,12rem),1fr));gap:.6rem;margin:0 0 1rem}
    .budget-summary div{padding:.75rem;border:1px solid var(--line);border-radius:.65rem;background:var(--canvas)}
    .budget-summary dt{font-size:.78rem;color:var(--muted)}
    .budget-summary dd{font-weight:700;margin:.2rem 0 0}
    .budget-amount{font-variant-numeric:tabular-nums;white-space:nowrap}
    .overspend{color:#991b1b;font-weight:700}
    :host-context(.dark) .overspend{color:#fca5a5}
    .edit-row{display:flex;align-items:end;gap:.5rem;flex-wrap:wrap;padding:.55rem 0}
    .edit-row input{width:12rem;max-width:100%}
    .hint{font-size:.78rem;margin-top:.6rem}
    .budget-action{white-space:normal}
    .message:empty{display:none}
    @media(max-width:590px){.budget-toolbar form,.budget-toolbar form label{width:100%}}
  `],
  template:`
    <section class="panel" aria-labelledby="budget-heading" [attr.aria-busy]="loading()">
      <div class="budget-toolbar">
        <div><h2 id="budget-heading">Expense budget</h2><p>Plan monthly spending by category and compare it with booked expenses.</p></div>
        <form (ngSubmit)="load(draftMonth)">
          <label>Budget month <input type="month" name="month" [(ngModel)]="draftMonth" min="1900-01" max="2100-12" required></label>
          <button mat-button type="submit" [disabled]="loading()||saving()">View month</button>
        </form>
      </div>
      @if(error()){<p class="error" role="alert">{{error()}}</p>}
      <p class="message" role="status">@if(loading()){Loading budgets…}@else{ {{status()}} }</p>
      @if(data();as budget){
        <dl class="budget-summary" [attr.aria-label]="'Budget totals for '+budget.month">
          <div><dt>Budgeted</dt><dd class="budget-amount">{{currency(budget.totals.amount)}}</dd></div>
          <div><dt>Booked expenses</dt><dd class="budget-amount">{{currency(budget.totals.actual)}}</dd></div>
          <div><dt>Remaining</dt><dd class="budget-amount" [class.overspend]="negative(budget.totals.remaining)">{{currency(budget.totals.remaining)}}</dd></div>
        </dl>
        <div class="table-scroll"><table>
          <caption class="sr-only">Monthly budgets for {{budget.month}}</caption>
          <thead><tr><th scope="col">Category</th><th scope="col">Budget</th><th scope="col">Actual</th><th scope="col">Remaining</th><th scope="col">Action</th></tr></thead>
          <tbody>
            @for(row of budget.rows;track row.category){
              <tr>
                <th scope="row">{{name(row.category)}}</th><td class="budget-amount">{{currency(row.amount)}}</td>
                <td class="budget-amount">{{currency(row.actual)}}</td>
                <td class="budget-amount" [class.overspend]="negative(row.remaining)">{{currency(row.remaining)}}</td>
                <td>@if(editable()){<button mat-button class="budget-action" type="button" (click)="edit(row)" [disabled]="loading()||saving()"
                  [attr.aria-label]="(row.id===null?'Set ':'Edit ')+name(row.category)+' budget'">{{row.id===null?'Set budget':'Edit'}}</button>}</td>
              </tr>
              @if(editing()?.category===row.category){
                <tr><td colspan="5">
                  <form class="edit-row" (ngSubmit)="save(row,budget.month)">
                    <label>{{name(row.category)}} target in ₹
                      <input type="text" inputmode="decimal" name="amount" [(ngModel)]="draftAmount"
                        pattern="[0-9]{1,17}([.][0-9]{1,2})?" autocomplete="off" maxlength="20" required>
                    </label>
                    <button mat-flat-button type="submit" [disabled]="saving()">{{saving()?'Saving…':'Save budget'}}</button>
                    <button mat-button type="button" (click)="editing.set(null)" [disabled]="saving()">Cancel</button>
                  </form>
                </td></tr>
              }
            }
          </tbody>
        </table></div>
        <p class="hint">Actuals use the expense’s booked date, including unbudgeted categories. A dash means no category budget was set.</p>
      }
    </section>
  `
})
export class BudgetsComponent {
  readonly token=input.required<string>();
  readonly editable=input(true);
  readonly data=signal<Budget|null>(null);
  readonly editing=signal<Row|null>(null);
  readonly loading=signal(false);
  readonly saving=signal(false);
  readonly error=signal('');
  readonly status=signal('');
  draftMonth=thisMonth();
  draftAmount='';
  private readonly http=inject(HttpClient);
  private readonly destroyRef=inject(DestroyRef);
  private readonly integers=new Intl.NumberFormat('en-IN');
  private epoch=0;

  constructor(){effect(()=>{if(this.token())untracked(()=>this.load(this.draftMonth));});}
  private headers(){return new HttpHeaders({Authorization:'Bearer '+this.token()});}
  name(value:string){return value[0]+value.slice(1).toLowerCase();}
  negative(value:string|null){return value?.startsWith('-')??false;}
  currency(value:string|null){
    if(value===null)return '—';
    const negative=this.negative(value);
    const [left,right]=(negative?value.slice(1):value).split('.');
    return (negative?'−':'')+'₹'+this.integers.format(BigInt(left))+'.'+(right??'').padEnd(2,'0');
  }

  load(month:string){
    if(this.saving())return;
    const epoch=++this.epoch;
    if(!/^\d{4}-\d{2}$/.test(month)){
      this.error.set('Choose a valid month.');return;
    }
    this.loading.set(true);this.editing.set(null);this.error.set('');
    this.http.get<Budget>('/api/budgets?month='+encodeURIComponent(month),{headers:this.headers()})
      .pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next:value=>{if(epoch!==this.epoch)return;this.data.set(value);this.loading.set(false);},
        error:()=>{if(epoch!==this.epoch)return;this.error.set('Unable to load the selected budget month.');this.loading.set(false);}
      });
  }

  edit(row:Row){
    this.status.set('');this.error.set('');this.draftAmount=row.amount??'';this.editing.set(row);
  }

  save(row:Row,month:string){
    if(this.saving())return;
    const amount=this.draftAmount.trim();
    if(!/^\d{1,17}(?:\.\d{1,2})?$/.test(amount)){
      this.error.set('Enter a nonnegative amount with up to two decimal places.');return;
    }
    this.saving.set(true);this.error.set('');
    const headers=this.headers();
    const request=row.id===null
      ?this.http.post('/api/budgets',{month,category:row.category,amount},{headers})
      :this.http.put('/api/budgets/'+row.id,{version:row.version,amount},{headers});
    request.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next:()=>{this.saving.set(false);this.status.set(this.name(row.category)+' budget saved.');this.load(month);},
      error:result=>{this.saving.set(false);this.error.set(result.status===409?'This budget changed. Refresh the month before saving.':'Unable to save this budget.');}
    });
  }
}
