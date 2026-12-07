import { ChangeDetectionStrategy, Component, inject, input, output, signal } from '@angular/core';
import { HttpClient, HttpHeaders } from '@angular/common/http';
import { FormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { PermissionGrants } from './session-client';

export const builtInRoles = ['SUPER_ADMIN','BUSINESS_OWNER','MANAGER','SALES_EXECUTIVE','INVENTORY_MANAGER','ACCOUNTANT'] as const;
export type BuiltInRole = typeof builtInRoles[number];
export type PermissionLevel = 'READ' | 'WRITE';
export interface CustomRole {
  id: number;
  version: number;
  name: string;
  baseRole: BuiltInRole;
  enabled: boolean;
  permissions: PermissionGrants;
}
interface AreaOption { area: string; label: string; readTemplates: BuiltInRole[]; writeTemplates: BuiltInRole[]; }
export function roleLabel(role: BuiltInRole): string {
  return role.toLowerCase().split('_').map(p=>p[0].toUpperCase()+p.slice(1)).join(' ');
}

@Component({
  selector:'crm-custom-roles',
  standalone:true,
  imports:[FormsModule,MatButtonModule],
  changeDetection:ChangeDetectionStrategy.OnPush,
  styles:[`
    .role-grid{display:grid;grid-template-columns:repeat(auto-fit,minmax(min(100%,16rem),1fr));gap:1rem}
    .role-fieldset{margin:1rem 0;padding:1rem;border:1px solid var(--line);border-radius:.65rem;min-width:0}
    .role-actions{display:flex;flex-wrap:wrap;gap:.5rem;align-items:center}
    .hint{color:var(--muted);line-height:1.55}
    .toggle{display:flex;align-items:center;gap:.5rem}
    .toggle input{width:auto;margin:0}
    .role-list{margin-top:1rem}
    .role-list td:first-child{font-weight:600;overflow-wrap:anywhere}
  `],
  template:`
    <article class="panel" aria-labelledby="custom-role-title">
      <div class="table-toolbar">
        <div><h2 id="custom-role-title">Custom roles</h2>
        <p class="hint">Start with no access. Choose only the workspaces and actions this role needs. A custom role cannot exceed its built-in template or manage security and workflow settings.</p></div>
        <div class="role-actions">
          <button mat-button type="button" [disabled]="saving()" (click)="refresh.emit(); loadOptions()">Refresh roles</button>
          <button mat-flat-button type="button" [disabled]="saving()||!options().length" (click)="start()">New custom role</button>
        </div>
      </div>
      @if(error()){<p class="error" role="alert">{{error()}}</p>}
      @if(notice()){<p role="status">{{notice()}}</p>}
      @if(draft();as item){
        <form (ngSubmit)="save(item)" aria-label="Custom role permissions">
          <h3>{{item.id ? 'Edit custom role' : 'Create custom role'}}</h3>
          <div class="role-grid">
            <label>Role name <input name="customRoleName" maxlength="64" minlength="2" required [(ngModel)]="item.name"></label>
            <label>Built-in template <select name="customRoleTemplate" aria-label="Built-in template" [ngModel]="item.baseRole" (ngModelChange)="setTemplate(item,$event)" [disabled]="!!item.id">
              @for(template of templates;track template){<option [value]="template">{{roleLabel(template)}}</option>}
            </select></label>
          </div>
          @if(item.id){
            <p class="hint">Disabling a role stops its users' business access immediately. You can re-enable it without reassigning accounts.</p>
            <label class="toggle"><input type="checkbox" name="customRoleEnabled" [(ngModel)]="item.enabled"> Enabled</label>
          }
          <fieldset class="role-fieldset">
            <legend>Workspace permissions</legend>
            <p class="hint">Read &amp; write also allows reading. Reports additionally require access to the underlying workspace.</p>
            <div class="role-grid">
              @for(option of options(); track option.area){
                @if(option.readTemplates.includes(item.baseRole)){
                  <label>{{option.label}} <select [name]="'grant-'+option.area" [attr.aria-label]="option.label" [ngModel]="item.permissions[option.area] ?? ''"
                    (ngModelChange)="setGrant(item,option.area,$event)">
                    <option value="">No access</option>
                    <option value="READ">Read only</option>
                    @if(option.writeTemplates.includes(item.baseRole)){<option value="WRITE">Read &amp; write</option>}
                  </select></label>
                }
              }
            </div>
          </fieldset>
          <div class="role-actions">
            <button mat-flat-button type="submit" [disabled]="saving()||item.name.trim().length<2">{{item.id ? 'Save custom role' : 'Create custom role'}}</button>
            <button mat-button type="button" [disabled]="saving()" (click)="draft.set(null)">Cancel</button>
          </div>
        </form>
      }
      @if(!roles().length){<p class="empty">No custom roles yet.</p>}
      @else{
        <div class="table-scroll role-list" tabindex="0" aria-label="Custom role list"><table>
          <thead><tr><th scope="col">Name</th><th scope="col">Template</th><th scope="col">Access</th><th scope="col">Status</th><th scope="col">Action</th></tr></thead>
          <tbody>@for(role of roles();track role.id){
            <tr><td>{{role.name}}</td><td>{{roleLabel(role.baseRole)}}</td><td>{{grantCount(role)}} workspace permissions</td>
            <td>{{role.enabled ? 'Enabled' : 'Disabled'}}</td><td><button mat-button type="button" [disabled]="saving()||!options().length" [attr.aria-label]="'Edit role '+role.name" (click)="start(role)">Edit</button></td></tr>
          }</tbody>
        </table></div>
      }
    </article>
  `,
})
export class CustomRolesComponent {
  readonly token=input.required<string>();
  readonly roles=input.required<CustomRole[]>();
  readonly refresh=output<void>();
  readonly changed=output<void>();
  readonly options=signal<AreaOption[]>([]);
  readonly draft=signal<CustomRole|null>(null);
  readonly saving=signal(false);
  readonly notice=signal('');
  readonly error=signal('');
  readonly templates=builtInRoles.filter(role=>role!=='SUPER_ADMIN');
  readonly roleLabel=roleLabel;
  private readonly http=inject(HttpClient);

  ngOnInit(){this.loadOptions();}
  private headers(){return new HttpHeaders({Authorization:'Bearer '+this.token()});}
  loadOptions(){
    this.error.set('');
    this.http.get<AreaOption[]>('/api/admin/custom-roles/options',{headers:this.headers()}).subscribe({
      next:rows=>this.options.set(rows),
      error:()=>{this.options.set([]);this.error.set('Could not load the available permissions.');},
    });
  }
  start(role?:CustomRole){
    this.error.set('');this.notice.set('');
    this.draft.set(role?{...role,permissions:{...role.permissions}}:{id:0,version:0,name:'',baseRole:'SALES_EXECUTIVE',enabled:true,permissions:{}});
  }
  setTemplate(draft:CustomRole,baseRole:BuiltInRole){
    this.draft.set({...draft,baseRole,permissions:{}});
  }
  setGrant(draft:CustomRole,area:string,value:PermissionLevel|''){
    const permissions={...draft.permissions};
    if(value) permissions[area]=value;
    else delete permissions[area];
    this.draft.set({...draft,permissions});
  }
  grantCount(role:CustomRole){return Object.keys(role.permissions).length;}
  save(role:CustomRole){
    if(this.saving())return;
    this.error.set('');this.notice.set('');this.saving.set(true);
    const common={name:role.name.trim(),permissions:role.permissions};
    const path='/api/admin/custom-roles';
    const request=role.id
      ? this.http.put<CustomRole>(path+'/'+role.id,{...common,version:role.version,enabled:role.enabled},{headers:this.headers()})
      : this.http.post<CustomRole>(path,{...common,baseRole:role.baseRole},{headers:this.headers()});
    request.subscribe({
      next:row=>{this.saving.set(false);this.draft.set(null);this.notice.set('Saved '+row.name+'.');this.changed.emit();},
      error:e=>{this.saving.set(false);this.error.set(e.status===409
        ? 'That name is already used, or the role changed. Refresh before trying again.'
        : 'Could not save the custom role. Check its name and permissions.');}
    });
  }
}
