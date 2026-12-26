import { ChangeDetectionStrategy, Component, effect, inject, input, signal, untracked } from '@angular/core';
import { HttpClient, HttpHeaders } from '@angular/common/http';
import { FormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { IntegrationSandboxComponent } from './integration-sandbox.component';

import { BuiltInRole as Role, CustomRole, CustomRolesComponent, builtInRoles as roles, roleLabel } from './custom-roles.component';

interface Account { id: number; version: number; username: string; role: Role; enabled: boolean; customRoleId: number | null; }
interface EditableAccount extends Account { access: string; }
interface Restriction { role:Role; capability:string; version:number|null; restricted:boolean; }
interface AuditEntry { id:number; actor:string; subject:string; action:string; detail:string; recordedAt:string; }
interface AccountPage { content: Account[]; totalPages: number; }
@Component({
  selector:'crm-accounts',standalone:true,imports:[FormsModule,MatButtonModule,IntegrationSandboxComponent,CustomRolesComponent],changeDetection:ChangeDetectionStrategy.OnPush,
  styles:[`
    .accounts{display:grid;gap:1rem}
    .settings-fields{display:grid;grid-template-columns:repeat(auto-fit,minmax(min(100%,13rem),1fr));gap:.8rem}
    .role-editor{min-width:10rem}
    .hint{margin:.6rem 0 1rem;color:var(--muted);line-height:1.55}
    td input[type=checkbox]{width:auto}
  `],
  template:`
    <div class="accounts">
      <crm-custom-roles [token]="token()" [roles]="customRoles()" (refresh)="loadRoles()" (changed)="loadRoles();loadAudit()"/>
      @if(rolesError()){<p role="alert" class="error">{{rolesError()}}</p>}
      <article class="panel">
        <h2>Create an account</h2>
        <p class="hint">Use a username without spaces, such as priya.store, and a password of at least 12 characters (maximum 72 UTF-8 bytes). Choose Inventory Manager for purchases or Sales Executive for customer sales. The bootstrap admin is managed by deployment settings.</p>
        <form (ngSubmit)="create()">
          <div class="settings-fields">
            <label>Username <input name="accountUsername" [(ngModel)]="name" required minlength="3" maxlength="80" autocomplete="off"></label>
            <label>Initial password <input name="initialPassword" [(ngModel)]="password" required type="password" minlength="12" maxlength="72" autocomplete="new-password"></label>
            <label>Role <select name="newRole" [(ngModel)]="access">
              <optgroup label="Built-in roles">@for(r of roles;track r){<option [value]="r">{{label(r)}}</option>}</optgroup>
              <optgroup label="Custom roles">@for(r of customRoles();track r.id){@if(r.enabled){<option [value]="'custom:'+r.id">{{r.name}}</option>}}</optgroup>
            </select></label>
          </div>
          <button mat-flat-button type="submit" [disabled]="saving()">Create account</button>
        </form>
      </article>
      <article class="panel">
        <div class="table-toolbar"><div><h2>Workspace accounts</h2><p class="hint">Changes to a role or sign-in status invalidate existing access tokens.</p></div><button mat-button (click)="load()" [disabled]="loading()">Refresh</button></div>
        @if(status()){<p role="status">{{status()}}</p>}
        @if(error()){<p class="error" role="alert">{{error()}}</p>}
        @if(recoveryTarget();as target){
          <section class="panel" aria-label="Password recovery code">
            <h3>Recover access for {{target.username}}</h3>
            @if(recoveryCode();as code){
              <p>This one-time code expires at {{when(code.expiresAt)}}. Share it only with the verified account holder through a private channel. It does not remove two-factor protection.</p>
              <output aria-label="Password recovery code">{{code.code}}</output>
              <button mat-button type="button" (click)="clearRecovery()">Hide code</button>
            }@else{
              <p>Generate a code for the verified account holder. Any previous recovery code stops working.</p>
              <button mat-flat-button type="button" [disabled]="saving()" (click)="issueRecovery(target)">Generate code</button>
              <button mat-button type="button" [disabled]="saving()" (click)="clearRecovery()">Cancel</button>
            }
          </section>
        }
        @if(loading()){<p role="status">Loading accounts…</p>}
        @else if(!accounts().length){<p class="empty">No additional accounts to show.</p>}
        @else{
          <div class="table-scroll"><table>
            <thead><tr><th scope="col">Username</th><th scope="col">Role</th><th scope="col">Sign-in enabled</th><th scope="col">Action</th></tr></thead>
            <tbody>@for(a of accounts();track a.id){
              <tr><td><strong>{{a.username}}</strong></td>
                <td><select class="role-editor" [attr.aria-label]="'Role for '+a.username" [(ngModel)]="a.access">
                  <optgroup label="Built-in roles">@for(r of roles;track r){<option [value]="r">{{label(r)}}</option>}</optgroup>
                  <optgroup label="Custom roles">
                    @for(r of customRoles();track r.id){@if(r.enabled||a.customRoleId===r.id){<option [value]="'custom:'+r.id">{{r.name}}{{r.enabled?'':' (disabled)'}}</option>}}
                    @if(a.customRoleId&&!lookup(a.customRoleId)){<option [value]="'custom:'+a.customRoleId">Custom role #{{a.customRoleId}}</option>}
                  </optgroup>
                </select></td>
                <td><input type="checkbox" [attr.aria-label]="'Sign-in enabled for '+a.username" [(ngModel)]="a.enabled"></td>
                <td><button mat-button [disabled]="saving()" (click)="save(a)">Save</button><button mat-button [disabled]="saving()||!a.enabled" (click)="openRecovery(a)">Recover access</button></td>
              </tr>}
            </tbody>
          </table></div>
        }
        <div class="pager"><button mat-button [disabled]="page()===0||loading()" (click)="move(-1)">Previous</button><span>Page {{page()+1}}</span><button mat-button [disabled]="page()+1>=totalPages()||loading()" (click)="move(1)">Next</button></div>
      </article>
      <article class="panel">
        <div class="table-toolbar"><div><h2>Limit sensitive actions</h2><p class="hint">Restrictions apply to the selected role. They cannot grant new permissions or remove administrator access.</p></div>
        <button mat-button (click)="loadPermissions()">Refresh policies</button></div>
        @if(permissionsError()){<p class="error" role="alert">{{permissionsError()}}</p>}
        @if(permissionChange();as change){
          <p>{{change.restricted?'Restore':'Block'}} {{human(change.capability)}} for {{label(change.role)}}?</p>
          <button mat-flat-button [disabled]="saving()" (click)="savePermission(change)">Confirm restriction change</button>
          <button mat-button [disabled]="saving()" (click)="permissionChange.set(null)">Cancel</button>
        }
        <div class="table-scroll"><table><thead><tr><th scope="col">Role</th><th scope="col">Action</th><th scope="col">Permission</th></tr></thead>
        <tbody>@for (row of permissions();track row.role+row.capability){
          <tr><td>{{label(row.role)}}</td><td>{{human(row.capability)}}</td><td>
            <button mat-button type="button" [disabled]="saving()||!!permissionChange()" (click)="permissionChange.set(row)"
              [attr.aria-label]="(row.restricted?'Restore ':'Block ')+human(row.capability)+' for '+label(row.role)">{{row.restricted?'Blocked':'Allowed'}}</button>
          </td></tr>}</tbody></table></div>
      </article>
      <article class="panel">
        <div class="table-toolbar"><div><h2>Access audit log</h2><p class="hint">Latest account changes. Passwords are never shown or logged.</p></div><button mat-button (click)="loadAudit()">Refresh log</button></div>
        @if(auditError()){<p class="error" role="alert">{{auditError()}}</p>}
        @else if(!audit().length){<p class="empty">No account changes recorded.</p>}
        @else{<div class="table-scroll" tabindex="0" aria-label="Account activity"><table>
          <thead><tr><th scope="col">When</th><th scope="col">Actor</th><th scope="col">Account</th><th scope="col">Change</th></tr></thead>
          <tbody>@for(event of audit();track event.id){<tr><td>{{when(event.recordedAt)}}</td><td>{{event.actor}}</td><td>{{event.subject}}</td><td>{{event.action.toLowerCase().replaceAll('_',' ')}} · {{event.detail}}</td></tr>}</tbody>
        </table></div>}
      </article>
    </div>
    <crm-integration-sandbox [token]="token()"/>
  `
})
export class AccountsComponent {
  readonly token=input.required<string>();
  private readonly http=inject(HttpClient);
  readonly roles=roles;
  readonly accounts=signal<EditableAccount[]>([]);
  readonly customRoles=signal<CustomRole[]>([]);
  readonly rolesError=signal('');
  readonly audit=signal<AuditEntry[]>([]);
  readonly auditError=signal('');
  readonly permissions=signal<Restriction[]>([]);
  readonly permissionsError=signal('');
  readonly permissionChange=signal<Restriction|null>(null);
  readonly page=signal(0);
  readonly totalPages=signal(0);
  readonly loading=signal(false);
  readonly saving=signal(false);
  readonly error=signal('');
  readonly status=signal('');
  readonly recoveryTarget=signal<Account|null>(null);
  readonly recoveryCode=signal<{code:string;expiresAt:string}|null>(null);
  name='';
  password='';
  access:string='SALES_EXECUTIVE';

  constructor(){effect(()=>{if(this.token())untracked(()=>{this.load();this.loadAudit();this.loadPermissions();this.loadRoles()});});}
  readonly label=roleLabel;
  lookup(id:number){return this.customRoles().find(role=>role.id===id);}
  loadRoles():void{
    this.rolesError.set('');
    this.http.get<CustomRole[]>('/api/admin/custom-roles',{headers:this.headers()}).subscribe({
      next:rows=>this.customRoles.set(rows),
      error:()=>this.rolesError.set('Could not load custom roles. Refresh roles before changing assignments.'),
    });
  }
  private roleAssignment(access:string, existing?:Account){
    if(!access.startsWith('custom:'))return {role:access as Role,customRoleId:null};
    const id=Number(access.substring(7));
    const template=this.lookup(id)?.baseRole ?? (existing?.customRoleId===id ? existing.role : undefined);
    return template ? {role:template,customRoleId:id} : null;
  }
  private headers():HttpHeaders {return new HttpHeaders({Authorization:'Bearer '+this.token()});}
  load():void {
    this.error.set(''); this.loading.set(true);
    this.http.get<AccountPage>('/api/admin/accounts?page='+this.page(),{headers:this.headers()}).subscribe({
      next:r=>{this.accounts.set(r.content.map(a=>({...a,access:a.customRoleId?'custom:'+a.customRoleId:a.role})));this.totalPages.set(r.totalPages);this.loading.set(false);},
      error:()=>{this.accounts.set([]);this.error.set('Unable to load accounts. Administrator access is required.');this.loading.set(false);}
    });
  }
  when(date:string):string {return new Intl.DateTimeFormat('en-IN',{dateStyle:'medium',timeStyle:'short',timeZone:'Asia/Kolkata'}).format(new Date(date));}
  loadAudit():void{
    this.auditError.set('');
    this.http.get<{content:AuditEntry[]}>('/api/admin/accounts/audit',{headers:this.headers()}).subscribe({
      next:r=>this.audit.set(r.content),
      error:()=>this.auditError.set('Unable to load account activity.')
    });
  }
  move(by:number):void { this.page.update(n=>Math.max(0,n+by));this.load(); }
  create():void{
    if(this.saving())return;
    this.status.set('');
    if(!/^[a-zA-Z0-9_.@-]{3,80}$/.test(this.name.trim())){
      this.error.set('Username must contain 3–80 letters, numbers, dots, underscores, @ or hyphens. Do not use spaces.');return;
    }
    if(!this.password?.trim()||this.password.length<12||this.password.includes('\0')){
      this.error.set('Initial password must contain at least 12 characters.');return;
    }
    if(new TextEncoder().encode(this.password).length>72){
      this.error.set('Initial password exceeds 72 UTF-8 bytes. Shorten it.');return;
    }
    const assignment=this.roleAssignment(this.access);
    if(!assignment){this.error.set('Select an available role.');return;}
    const data={username:this.name.trim(),password:this.password,...assignment};
    this.password='';this.saving.set(true);this.error.set('');this.status.set('');
    this.http.post<Account>('/api/admin/accounts',data,{headers:this.headers()}).subscribe({
      next:r=>{this.saving.set(false);this.name='';this.status.set('Created '+r.username+'.');this.page.set(0);this.load();this.loadAudit();},
      error:e=>{this.saving.set(false);this.error.set(e.status===409?'That username already exists.':'Could not create the account. Check the username and password requirements.');}
    });
  }
  human(value:string){return value.toLowerCase().replaceAll('_',' ');}
  loadPermissions(){
    this.permissionsError.set('');
    this.http.get<Restriction[]>('/api/admin/write-permissions',{headers:this.headers()}).subscribe({
      next:r=>this.permissions.set(r),error:()=>this.permissionsError.set('Could not load permission policies.')
    });
  }
  savePermission(change:Restriction){
    if(this.saving())return;
    this.saving.set(true);
    this.http.put<Restriction>('/api/admin/write-permissions/'+change.role+'/'+change.capability,
      {version:change.version,restricted:!change.restricted},{headers:this.headers()}).subscribe({
        next:()=>{this.saving.set(false);this.permissionChange.set(null);this.loadPermissions();this.loadAudit();},
        error:()=>{this.saving.set(false);this.permissionChange.set(null);this.permissionsError.set('Could not save the policy. Refresh to review the current version.');}
    });
  }
  clearRecovery(){this.recoveryTarget.set(null);this.recoveryCode.set(null);}
  openRecovery(a:Account){this.clearRecovery();this.recoveryTarget.set(a);}
  issueRecovery(a:Account){
    if(this.saving())return;
    this.error.set('');this.saving.set(true);
    this.http.post<{code:string;expiresAt:string}>('/api/admin/accounts/'+a.id+'/password-recovery',
      {version:a.version},{headers:this.headers()}).subscribe({
        next:r=>{this.saving.set(false);this.recoveryCode.set(r);this.loadAudit();},
        error:()=>{this.saving.set(false);this.error.set('Could not issue a recovery code. Refresh this account before retrying.');}
    });
  }
  save(a:EditableAccount):void{
    if(this.saving())return;
    const assignment=this.roleAssignment(a.access,a);
    if(!assignment){this.error.set('Select an available role.');return;}
    this.saving.set(true);this.error.set('');this.status.set('');
    this.http.put<Account>('/api/admin/accounts/'+a.id,{version:a.version,...assignment,enabled:a.enabled,
      clearCustomRole:!!a.customRoleId&&!assignment.customRoleId},{headers:this.headers()}).subscribe({
      next:r=>{this.saving.set(false);this.status.set('Saved access for '+r.username+'.');this.load();this.loadAudit();},
      error:e=>{this.saving.set(false);this.error.set(e.status===409?'Access cannot be changed for this account, or the account was modified. Refresh before retrying.':'Could not save account access.');}
    });
  }
}
