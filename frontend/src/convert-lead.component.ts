import {ChangeDetectionStrategy, Component, DestroyRef, inject, input, output, signal} from '@angular/core';
import {HttpClient,HttpHeaders} from '@angular/common/http';
import {A11yModule} from '@angular/cdk/a11y';
import {MatButtonModule} from '@angular/material/button';
import {takeUntilDestroyed} from '@angular/core/rxjs-interop';

type Conversion={leadId:number;customerId:number;convertedAt:string;created:boolean};

@Component({
  selector:'crm-convert-lead',standalone:true,imports:[A11yModule,MatButtonModule],
  changeDetection:ChangeDetectionStrategy.OnPush,
  styles:[`
    .modal p{margin:.7rem 0;white-space:normal;color:var(--muted)}
    .modal .error{color:var(--danger-text,#b91c1c)}
  `],
  template:`
    <button mat-button type="button" (click)="confirm.set(true)" [disabled]="customer()!==null || pending()">{{customer()!==null?'Converted':'Convert'}}</button>
    @if(confirm()){
      <div class="modal-backdrop">
        <section class="panel modal" role="dialog" aria-modal="true" aria-label="Convert lead" cdkTrapFocus [cdkTrapFocusAutoCapture]="true" (keydown.escape)="close()">
          <div class="table-toolbar"><h2>Convert {{leadName() || 'this lead'}}?</h2></div>
          <p>This creates and links one customer record using the lead’s contact details, and moves the lead to Won. The original lead and its notes stay in the Leads directory. Existing customers will not be merged.</p>
          @if(error()){<p class="error" role="alert">{{error()}}</p>}
          <div class="form-actions">
            <button mat-button type="button" cdkFocusInitial (click)="close()" [disabled]="pending()">Cancel</button>
            <button mat-flat-button type="button" (click)="convert()" [disabled]="pending()">{{pending()?'Converting…':'Convert to customer'}}</button>
          </div>
        </section>
      </div>
    }
    @if(customer()!==null){<span class="sr-only" role="status">Customer linked.</span>}
  `
})
export class ConvertLeadComponent {
  readonly token=input.required<string>();
  readonly leadId=input.required<number>();
  readonly version=input.required<number>();
  readonly leadName=input('');
  readonly converted=output<number>();
  readonly confirm=signal(false);
  readonly pending=signal(false);
  readonly error=signal('');
  readonly customer=signal<number|null>(null);
  private readonly http=inject(HttpClient);
  private readonly destroyRef=inject(DestroyRef);

  close():void {
    if(this.pending())return;
    this.confirm.set(false);this.error.set('');
  }

  convert():void {
    if(this.pending()||this.customer()!==null)return;
    this.error.set('');this.pending.set(true);
    const headers=new HttpHeaders({Authorization:'Bearer '+this.token()});
    this.http.post<Conversion>('/api/leads/'+this.leadId()+'/convert',{version:this.version()},{headers})
      .pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next:result=>{
          this.pending.set(false);this.customer.set(result.customerId);this.confirm.set(false);
          this.converted.emit(result.customerId);
        },
        error:result=>{
          this.pending.set(false);this.error.set(result.status===409?'This lead changed. Refresh the directory before converting.':'Unable to convert this lead.');
        }
      });
  }
}
