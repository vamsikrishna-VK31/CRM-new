import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, inject, input, output, signal } from '@angular/core';
import { HttpClient, HttpHeaders } from '@angular/common/http';
import { FormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';

type FactorStatus={available:boolean;enrolled:boolean};
type Enrollment={key:string;expiresAt:string};

@Component({
 selector:'crm-account-security',imports:[FormsModule,MatButtonModule],changeDetection:ChangeDetectionStrategy.OnPush,
 styles:[`.factor-form{display:grid;gap:1rem;max-width:32rem;margin-top:1rem}.factor-key{overflow-wrap:anywhere;user-select:all}`],
 template:`
 <article class="panel">
   <h2>Authenticator app</h2>
   <p>Use a six-digit code from your authenticator when signing in. Changing this setting signs you out of all sessions.</p>
   @if (error()) { <p class="error" role="alert">{{error()}}</p> }
   @if (status(); as access) {
     <p role="status">{{access.enrolled?'Authenticator is enabled.':'Authenticator is not enrolled.'}}</p>
     @if (!access.available) { <p>Setup is unavailable for this account. Contact your workspace administrator.</p> }
     @else {
       <form class="factor-form" (ngSubmit)="apply(access.enrolled)">
         @if (enrollment(); as setup) {
           <p>Add an entry in your authenticator app using a time-based setup key. Keep this key private and verify with a new code.</p>
           <output class="factor-key" aria-label="Authenticator setup key">{{setup.key}}</output>
         }
         <label>Current password<input name="factorPassword" [(ngModel)]="password" required maxlength="72" type="password" autocomplete="current-password"></label>
         @if (access.enrolled || enrollment()) {
           <label>Authenticator code<input name="factorCode" [(ngModel)]="code" required pattern="[0-9]{6}" maxlength="6" inputmode="numeric" autocomplete="one-time-code"></label>
         }
         <div class="form-actions">
           @if (enrollment()) {<button mat-button type="button" [disabled]="busy()" (click)="cancel()">Cancel setup</button>}
           <button mat-flat-button type="submit" [disabled]="busy()||!password||(!!enrollment()||access.enrolled)&&!validCode()">
             {{access.enrolled?'Disable authenticator':enrollment()?'Enable authenticator':'Get setup key'}}
           </button>
         </div>
       </form>
     }
   } @else if (!error()) { <p role="status">Checking sign-in settings…</p> }
 </article>`
})
export class AccountSecurityComponent implements OnInit {
 readonly token=input.required<string>();
 readonly accessChanged=output<void>();
 readonly status=signal<FactorStatus|null>(null);
 readonly enrollment=signal<Enrollment|null>(null);
 readonly error=signal('');
 readonly busy=signal(false);
 private readonly http=inject(HttpClient);
 private readonly destroy=inject(DestroyRef);
 readonly path='/api/auth/authenticator';
 password='';code='';
 private headers(){return new HttpHeaders({Authorization:'Bearer '+this.token()});}
 ngOnInit(){
   this.http.get<FactorStatus>(this.path,{headers:this.headers()}).pipe(takeUntilDestroyed(this.destroy)).subscribe({
     next:r=>this.status.set(r),error:()=>this.error.set('Unable to load sign-in settings.')
   });
 }
 validCode(){return /^[0-9]{6}$/.test(this.code);}
 cancel(){this.enrollment.set(null);this.password='';this.code='';this.error.set('');}
 apply(enrolled:boolean){
   if(this.busy()||!this.password||!this.status()?.available)return;
   const confirm=enrolled||!!this.enrollment();
   if(confirm&&!this.validCode())return;
   const body={password:this.password,...(confirm?{code:this.code}:{})};this.password='';this.code='';
   this.busy.set(true);this.error.set('');
   this.http.post<Enrollment|null>(this.path+(enrolled?'/disable':confirm?'/confirm':'/setup'),body,{headers:this.headers()})
     .pipe(takeUntilDestroyed(this.destroy)).subscribe({
       next:r=>{this.busy.set(false);if(r)this.enrollment.set(r);else{this.cancel();this.accessChanged.emit();}},
       error:e=>{this.busy.set(false);if(e.status===409)this.enrollment.set(null);
         this.error.set(e.status===401?'Check your password and wait for a fresh authenticator code.':e.status===429?'Too many attempts. Wait before retrying.':'Could not update the authenticator. Restart setup if the key expired.');}
     });
 }
}
