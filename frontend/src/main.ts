import {ShopInbox} from './shop-inbox';
import {Component, HostListener, Injector, afterNextRender, computed, inject, signal, viewChild} from '@angular/core';
import {bootstrapApplication} from '@angular/platform-browser';
import {FormsModule} from '@angular/forms';
import {HttpClient, HttpHeaders, provideHttpClient} from '@angular/common/http';
import {MatButtonModule} from '@angular/material/button';
import {provideStore} from '@ngrx/store';
import {A11yModule} from '@angular/cdk/a11y';
import {WorkspaceIcon} from './workspace-icon';
import {DashboardComponent} from './dashboard.component';
import {AnalyticsComponent} from './analytics.component';
import {CustomRoleProfile,SessionClient,SessionInfo} from './session-client';
import {PurchasesComponent} from './purchases.component';
import {ReportsComponent} from './reports.component';
import {AccountSecurityComponent} from './account-security.component';
import {AccountsComponent} from './accounts.component';
import {TasksComponent} from './tasks.component';
import {InvoicesComponent} from './invoices.component';
import {LeadBoardComponent} from './lead-board.component';
import {CustomerTimelineComponent} from './customer-timeline.component';
import {ContactWorkComponent} from './contact-work.component';
import {ContactViewsComponent,ContactFilter} from './contact-views.component';
import {contactDirectoryPath,ContactKind} from './contact-directory-path';
import {CollectionsComponent} from './collections.component';
import {SupplierSettlementsComponent} from './supplier-settlements.component';
import {ReconciliationComponent} from './reconciliation.component';
import {SalesReturnsComponent} from './sales-returns.component';
import {StockTrackingComponent} from './stock-tracking.component';
import {ConvertLeadComponent} from './convert-lead.component';
import {GlobalSearchComponent} from './global-search.component';
import {OrderPipelineComponent} from './order-pipeline.component';
import {BudgetsComponent} from './budgets.component';
import {EmployeesComponent} from './employees.component';
import {WarehousesComponent} from './warehouses.component';
import {NotificationsComponent} from './notifications.component';
import {WorkflowRulesComponent} from './workflow-rules.component';
import {readPreference, writePreference} from './workspace-preferences';
import {canApproveSalesOrders,canIssueInvoices,canManageCatalog,canPostSales,canPostSalesReturns,canRecordSupplierSettlements,canRecordPayments,allowedReportKinds,isWorkspaceVisible,startingWorkspace} from './workspace-access';
import {CatalogComponent} from './catalog.component';
import {ProductLookupComponent} from './product-lookup.component';
import {SalesComponent} from './sales.component';
import {ExpensesComponent} from './expenses.component';
type Contact={id?:number;version?:number;name:string;company?:string;email?:string;phone?:string;source?:string;priority?:string;assignee?:string;gstNumber?:string;address?:string;segment?:string;rating?:number;stage?:string;notes?:string;followUp?:string};
type Field={key:keyof Contact;label:string;type?:string;options?:string[]};
@Component({selector:'crm-root',imports:[ShopInbox,SupplierSettlementsComponent,ProductLookupComponent,ReconciliationComponent,FormsModule,MatButtonModule,A11yModule,WorkspaceIcon,CatalogComponent,SalesComponent,ExpensesComponent,DashboardComponent,PurchasesComponent,ReportsComponent,AccountsComponent,AccountSecurityComponent,TasksComponent,InvoicesComponent,LeadBoardComponent,EmployeesComponent,WarehousesComponent,NotificationsComponent,WorkflowRulesComponent,CustomerTimelineComponent,ConvertLeadComponent,GlobalSearchComponent,OrderPipelineComponent,BudgetsComponent,ContactWorkComponent,ContactViewsComponent,CollectionsComponent,AnalyticsComponent,SalesReturnsComponent,StockTrackingComponent],template:`
@if(!authReady()){
 <main class="session-restore" [class.dark-login]="dark()"><div class="session-restore-card" role="status" aria-live="polite">
  <span class="brandmark" aria-hidden="true">C</span><div><b>CRM-New</b><p>Restoring your workspace…</p></div>
 </div></main>
}@else if(!token()){
<main class="login" [class.dark-login]="dark()"><div class="login-story"><div class="brand"><span class="brandmark">C</span> CRM-New</div><div><span class="eyebrow">BUSINESS WORKSPACE</span><h1>One workspace. A better way to run your business.</h1><p>Manage relationships, sales, operations and finances in a unified platform.</p></div><small>CRM-New · Business management</small></div><div class="login-body">@if(recovering()){<form (ngSubmit)="recoverPassword()"><span class="eyebrow">ACCOUNT RECOVERY</span><h1>Reset your password</h1><p>Ask your workspace administrator for a one-time recovery code. An existing authenticator is still required to sign in.</p><label>Username<input name="recoveryUser" [(ngModel)]="username" required autocomplete="username" maxlength="80"></label><label>Recovery code<input type="password" name="recoveryCode" [(ngModel)]="recoveryCode" required autocomplete="off" maxlength="43"></label><label>New password<input type="password" name="newPassword" [(ngModel)]="newPassword" required minlength="12" maxlength="72" autocomplete="new-password"></label>@if(authError()){<p class="error" role="alert">{{authError()}}</p>}<button mat-flat-button type="submit" [disabled]="loginBusy()">Reset password</button><button mat-button type="button" [disabled]="loginBusy()" (click)="toggleRecovery(false)">Back to sign in</button></form>}@else{<form (ngSubmit)="login()"><span class="eyebrow">SECURE ACCESS</span><h1>Welcome back</h1><p>Sign in to your business account.</p><label>Username<input name="user" autocomplete="username" [(ngModel)]="username" required></label><label>Password<input name="password" type="password" autocomplete="current-password" [(ngModel)]="password" required></label><details><summary>Use an authenticator code</summary><label>Authenticator code<input name="authCode" [(ngModel)]="authCode" inputmode="numeric" autocomplete="one-time-code" pattern="[0-9]{6}" maxlength="6"></label></details><button mat-flat-button type="submit" [disabled]="loginBusy()||logoutPending()">{{loginBusy()?'Signing in…':'Sign in'}}</button>
 @if(authError()){<p class="error" role="alert">{{authError()}}</p>}
 @if(recoveryNotice()){<p role="status">{{recoveryNotice()}}</p>}<button mat-button type="button" [disabled]="loginBusy()" (click)="toggleRecovery(true)">Use a password recovery code</button>
 @if(logoutUnconfirmed()){<button mat-button type="button" (click)="logout()" [disabled]="logoutPending()">{{logoutPending()?'Retrying…':'Retry server sign-out'}}</button>}</form>}</div></main>
} @else {
<div class="shell" [class.dark]="dark()" (keydown.escape)="closeMobile(true)" [class.compact]="compact()" [class.mobile-open]="mobile()">
@if(!mobile()&&!notificationsOpen()&&!timeline()&&!searchOpen()){<a class="skip-link" href="#workspace-content" (click)="skip($event)">Skip to main content</a>}
@if(mobile()){<button class="overlay" aria-label="Close menu" (click)="closeMobile(true)"></button>}
<aside id="sidebar-links" class="sidebar" [attr.inert]="notificationsOpen()||timeline()||searchOpen()?'':null"><div class="brand"><span class="brandmark">C</span><div class="nav-label">CRM-New<small>BUSINESS WORKSPACE</small></div></div><div class="nav-search"><input aria-label="Search modules" placeholder="Find a module…" [ngModel]="query()" (ngModelChange)="query.set($event)"></div>
<nav aria-label="Main navigation">@for(group of filtered();track group.name){<div class="nav-group"><div class="nav-heading">{{group.name}}</div>@for(item of group.items;track item.label){<a class="nav" [href]="workspaceHref(item.label)" [class.active]="selected()===item.label" [attr.aria-current]="selected()===item.label?'page':null" [attr.aria-label]="item.label" [title]="item.label" (click)="goTo($event,item.label)"><span class="nav-icon"><crm-workspace-icon [name]="item.label"/></span><span class="nav-label">{{item.label}}</span>@if(!item.live){<span class="nav-plan">Planned</span>}</a>}</div>} @empty {<p class="nav-no-results">No matching workspaces.</p>}</nav><div class="sidebar-footer"><span class="avatar">CN</span><div class="nav-label">CRM-New<small>Business workspace</small></div></div></aside>
<main class="workspace" [attr.inert]="mobile()||notificationsOpen()||timeline()?'':null">
<header class="topbar" [class.search-open]="searchOpen()">
 <button class="icon-button desktop-toggle" aria-label="Toggle sidebar density" [attr.aria-pressed]="compact()" (click)="toggleCompact()"><crm-workspace-icon name="menu"/></button>
 <button id="mobile-menu-trigger" class="icon-button mobile-toggle" aria-label="Open sidebar" aria-controls="sidebar-links" [attr.aria-expanded]="mobile()" (click)="openMobile()"><crm-workspace-icon name="menu"/></button>
 <div class="crumb"><span>Workspace</span> <span aria-hidden="true">/</span> <b>{{selected()}}</b></div>
 @if(!customRole()){<crm-global-search [token]="token()" (openWorkspace)="select($event,true)"/>}
 @if(notificationsAccessible()&&selected()!=='Notifications'){<button id="notification-trigger" class="icon-button" aria-label="Open notifications" aria-controls="notifications-drawer" [attr.aria-expanded]="notificationsOpen()" (click)="notificationsOpen.set(true)"><svg width="19" height="19" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.75" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M18 8a6 6 0 1 0-12 0c0 7-3 8-3 8h18s-3-1-3-8M10 20a2 2 0 0 0 4 0"/></svg></button>}<button class="icon-button" [attr.aria-label]="dark()?'Switch to light mode':'Switch to dark mode'" (click)="toggleTheme()"><crm-workspace-icon [name]="dark()?'sun':'moon'"/></button><span class="workspace-user"><span class="avatar" aria-hidden="true">{{initials(userLabel())}}</span><span class="username-label" [attr.title]="customRole()?.name??null">{{userLabel()}}</span></span><button class="signout" mat-button (click)="logout()" [disabled]="logoutPending()">Sign out</button>
</header>
<section id="workspace-content" tabindex="-1" class="content" [attr.inert]="searchOpen()?'':null">
@if(customRole();as profile){
 <p class="alert" role="status">{{profile.enabled ? 'Custom role: '+profile.name : 'Your custom role is disabled. Contact your administrator for workspace access.'}}</p>
}
@if(selected()!=='Dashboard'){
 <div class="page-header"><div><span class="eyebrow">{{currentGroup()}}</span><h1>{{selected()}}</h1><p>{{description()}}</p></div>@if(isContact()&&contactWritable()){<button mat-flat-button (click)="open()">+ Add {{selected()==='Leads'?'lead':'customer'}}</button>}</div>
 @if(error()&&!editing()){<div class="error alert" role="alert">{{error()}}</div>}
 @if(conversionNotice()){<p class="conversion-notice" role="status">{{conversionNotice()}}</p>}
}
@if(selected()==='Dashboard'){
 <crm-owner-dashboard [token]="token()" [dark]="dark()" [role]="role()" (selectWorkspace)="select($event,true)"/>
} @else if(selected()==='Business Intelligence'||selected()==='Profit Analytics'){
 <crm-analytics [token]="token()" [editable]="canWrite('ANALYTICS')" [profitMode]="selected()==='Profit Analytics'" [dark]="dark()"/>
} @else if(isContact()){
@if(selected()==='Leads'){<div class="lead-view-controls" role="group" aria-label="Lead workspace view"><button [attr.aria-pressed]="leadView()==='list'" (click)="setLeadView('list')">List</button><button [attr.aria-pressed]="leadView()==='board'" (click)="setLeadView('board')">Board</button></div>@if(leadView()==='board'){<span class="lead-view-hint muted">Use List view to convert leads or access notes, tags, and saved views.</span>}}
@if(selected()==='Leads'&&leadView()==='board'){<crm-lead-board [token]="token()" [editable]="canWrite('LEADS')"/>}@else{
<article class="panel contact-directory">
 <details class="contact-saved-tools">
  <summary>Filters &amp; saved views @if(hasContactFilter()){<span class="status">Filter active</span>}</summary>
  <crm-contact-views [token]="token()" [editable]="contactWritable()" [kind]="contactKind()" (filterChange)="setContactFilter($event)"/>
 </details>
 <div class="table-toolbar directory-toolbar">
  <div><h2>{{selected()}} directory</h2><small>{{total()}} records</small></div>
  <div class="directory-tools">
   @if(records().length){<label class="directory-filter"><span class="sr-text">Filter this page</span>
    <input type="search" placeholder="Filter this page…" [ngModel]="recordQuery()" (ngModelChange)="recordQuery.set($event)"/>
   </label>}
   <button type="button" mat-button (click)="load()" [disabled]="loading()"><crm-workspace-icon name="refresh"/> Refresh</button>
  </div>
 </div>
 @if(loading()){<div class="empty" role="status">Loading records…</div>}
 @else if(error() && !editing() && !records().length){<div class="empty"><b>Records could not be loaded.</b><button mat-button (click)="load()">Try again</button></div>}
 @else if(records().length===0){<div class="empty"><span class="empty-icon"><crm-workspace-icon [name]="selected()"/></span><b>{{hasContactFilter()?'No records match these filters.':'No records available'}}</b>@if(!hasContactFilter()&&contactWritable()){<button mat-button (click)="open()">Create record</button>}</div>}
 @else if(!visibleRecords().length){<div class="empty" role="status"><b>No matches on this page.</b><button mat-button (click)="recordQuery.set('')">Clear filter</button></div>}
 @else{
 <div class="table-scroll contact-scroll" tabindex="0" [attr.aria-label]="selected()+' directory'">
 <table class="contact-table" role="table">
  <thead role="rowgroup"><tr role="row"><th scope="col" role="columnheader">Name</th><th scope="col" role="columnheader">Company</th><th scope="col" role="columnheader">Email</th><th scope="col" role="columnheader">Phone</th><th scope="col" role="columnheader">{{selected()==='Leads'?'Stage':'Segment'}}</th><th scope="col" role="columnheader">Actions</th></tr></thead>
  <tbody role="rowgroup">@for(record of visibleRecords();track record.id){<tr role="row">
   <td role="cell" class="contact-name"><div><span class="contact-avatar" aria-hidden="true">{{initials(record.name)}}</span><b>{{record.name}}</b></div></td>
   <td role="cell" data-title="Company">{{record.company||'—'}}</td>
   <td role="cell" data-title="Email">{{record.email||'—'}}</td>
   <td role="cell" data-title="Phone">{{record.phone||'—'}}</td>
   <td role="cell" [attr.data-title]="selected()==='Leads'?'Stage':'Segment'"><span class="status" [class.won]="record.stage==='WON'" [class.lost]="record.stage==='LOST'">{{selected()==='Leads'?stageLabel(record.stage):record.segment||'—'}}</span></td>
   <td role="cell" class="contact-actions">
  @if(record.id != null){
    @if(selected()==='Leads'){<button mat-button [id]="'contact-work-'+record.id" [attr.aria-label]="'Notes and tags for '+record.name" (click)="showContactWork(record.id,record.name,'contact-work-'+record.id)">Notes &amp; tags</button>}
    @if(selected()==='Customers'){
      @if(historyAllowed()){
        <button mat-button [id]="'contact-timeline-'+record.id" [attr.aria-label]="'Timeline for '+record.name" (click)="showTimeline(record.id,record.name,'contact-timeline-'+record.id)">Timeline</button>
      }@else{
        <button mat-button [id]="'contact-work-'+record.id" [attr.aria-label]="'Notes and tags for '+record.name" (click)="showContactWork(record.id,record.name,'contact-work-'+record.id)">Notes &amp; tags</button>
      }
    }@else if (convertedLeads().get(record.id);as customerId){
      @if(historyAllowed()&&canRead('CUSTOMERS')){<button mat-button [id]="'converted-lead-'+record.id" (click)="showTimeline(customerId,record.name,'converted-lead-'+record.id)">View linked customer</button>}
    }@else if(record.version!=null&&canWrite('LEADS')&&canWrite('CUSTOMERS')){
      <crm-convert-lead [token]="token()" [leadId]="record.id" [version]="record.version" [leadName]="record.name" (converted)="leadConverted(record.id,$event)"/>
    }
  }
  @if(contactWritable()){<button mat-button (click)="open(record)" [attr.aria-label]="'Edit '+record.name">Edit</button><button mat-button class="contact-delete" (click)="remove(record)" [attr.aria-label]="'Delete '+record.name">Delete</button>}
</td></tr>}</tbody></table></div>}
<div class="pager"><button mat-button [disabled]="page()===0||loading()" (click)="move(-1)">Previous</button><span>Page {{page()+1}} @if(recordQuery()){ · {{visibleRecords().length}} shown on this page }</span><button mat-button [disabled]="(page()+1)*25>=total()||loading()" (click)="move(1)">Next</button></div></article>}
} @else if(selected()==='Products'){<crm-product-lookup [token]="token()"/><crm-catalog [token]="token()" [stockAccess]="canRead('INVENTORY')&&canWrite('INVENTORY')&&canRead('PRODUCTS')" [editable]="canManageCatalog(role())&&canWrite('PRODUCTS')"/>} @else if(selected()==='Inventory'){@if(canRead('PRODUCTS')){<crm-product-lookup [token]="token()" [inventory]="true" (movementFilter)="inventoryProductFilter.set($event)" (clearMovementFilter)="inventoryProductFilter.set(null)"/>}<crm-catalog [token]="token()" [editable]="canWrite('INVENTORY')&&canRead('PRODUCTS')" [inventory]="true" [productFilterId]="inventoryProductFilter()" (clearProductFilter)="inventoryProductFilter.set(null)"/>} @else if(selected()==='Stock Tracking'){<crm-stock-tracking [token]="token()" [editable]="canWrite('INVENTORY')"/>} @else if(selected()==='Sales'){<crm-sales [token]="token()" [canAddCustomer]="canWrite('CUSTOMERS')" [canPost]="canPostSales(role())&&canWrite('SALES')&&canRead('PRODUCTS')&&canRead('CUSTOMERS')" [canPay]="canRecordPayments(role()) && canWrite('PAYMENTS') && writeAllowed('RECORD_CUSTOMER_PAYMENT')"/>} @else if(selected()==='Order Pipeline'){<crm-order-pipeline [token]="token()" [canManage]="canPostSales(role())&&canWrite('ORDERS')&&canRead('PRODUCTS')&&canRead('CUSTOMERS')" [canApprove]="canApproveSalesOrders(role()) && canWrite('ORDERS') && writeAllowed('APPROVE_QUOTES')" [canClose]="canApproveSalesOrders(role()) && canWrite('ORDERS') && writeAllowed('CLOSE_ORDER_REMAINDER')" [canShip]="canWrite('ORDERS')&&writeAllowed('POST_DELIVERIES')" [canConfigureApproval]="!customRole()&&(role()==='SUPER_ADMIN'||role()==='BUSINESS_OWNER')"/>} @else if(selected()==='Payments'){<crm-sales [token]="token()" [payments]="true" [canPay]="canRecordPayments(role()) && canWrite('PAYMENTS') && writeAllowed('RECORD_CUSTOMER_PAYMENT')"/>} @else if(selected()==='Sales Returns'){<crm-sales-returns [token]="token()" [canPost]="canPostSalesReturns(role())&&canWrite('SALES_RETURNS')&&canRead('SALES')"/>} @else if(selected()==='Supplier Settlements'){<crm-supplier-settlements [token]="token()" [showDebitMatches]="canRead('RECONCILIATION')" [allowDebitMatch]="!customRole()" [canRecord]="canRecordSupplierSettlements(role()) && canWrite('SUPPLIER_SETTLEMENTS') && writeAllowed('RECORD_SUPPLIER_SETTLEMENT')"/>} @else if(selected()==='Bank Reconciliation'){<crm-reconciliation [token]="token()" [canCorrect]="canIssueInvoices(role())&&canWrite('RECONCILIATION')" [editable]="canWrite('RECONCILIATION')"/>} @else if(selected()==='Collections'){<crm-collections [token]="token()" [editable]="canWrite('COLLECTIONS')"/>} @else if(selected()==='Expenses'){<crm-expenses [token]="token()" [editable]="canWrite('EXPENSES')"/>} @else if(selected()==='Budgets'){<crm-budgets [token]="token()" [editable]="canWrite('BUDGETS')"/>} @else if(selected()==='Purchases'){<crm-purchases [token]="token()" [editable]="canWrite('PURCHASES')"/>} @else if(selected()==='Reports'){<crm-reports [token]="token()" [includeEmployees]="role()!=='ACCOUNTANT'" [visibleKinds]="reportKinds()"/>} @else if(selected()==='Administration'&&role()==='SUPER_ADMIN'){@if(!customRole()){<shop-inbox [token]="token()"/>}<crm-accounts [token]="token()"/>} @else if(selected()==='Account security'){<crm-account-security [token]="token()" (accessChanged)="logout()"/>} @else if(selected()==='Tasks'){<crm-tasks [token]="token()" [editable]="canWrite('TASKS')"/>} @else if(selected()==='Invoices'){<crm-invoices [token]="token()" [canPay]="canRecordPayments(role()) && canWrite('PAYMENTS') && writeAllowed('RECORD_CUSTOMER_PAYMENT')" [canIssue]="canIssueInvoices(role()) && canWrite('INVOICES') && canRead('SALES') && writeAllowed('ISSUE_INVOICE')" [canRefund]="canIssueInvoices(role()) && canWrite('PAYMENTS') && writeAllowed('RECORD_CUSTOMER_REFUND')"/>} @else if(selected()==='Employees'){<crm-employees [token]="token()" [editable]="canWrite('EMPLOYEES')"/>} @else if(selected()==='Warehouses'){<crm-warehouses [token]="token()" [editable]="canWrite('INVENTORY')"/>} @else if(selected()==='Notifications'){<crm-notifications [token]="token()" [editable]="canWrite('NOTIFICATIONS')"/> @if(!customRole()&&(role()==='SUPER_ADMIN'||role()==='BUSINESS_OWNER')){<crm-workflow-rules [token]="token()"/>}} @else {<article class="panel planned-panel"><span class="empty-icon" aria-hidden="true">◇</span><div><span class="eyebrow">NOT CONNECTED</span><h2>{{selected()}} is not available yet</h2><p>This workspace has no connected workflow in this version. Existing CRM records are unaffected.</p><button mat-button (click)="goHome()">Back to workspace</button></div></article>}
</section></main>
@if(notificationsOpen()){
 <div class="notify-shade" (click)="closeNotifications()" aria-hidden="true"></div>
 <aside id="notifications-drawer" class="notification-drawer" role="dialog" aria-modal="true" aria-label="Notifications" cdkTrapFocus [cdkTrapFocusAutoCapture]="true" (keydown.escape)="closeNotifications()">
  <div class="notify-header"><div><span class="eyebrow">WORKSPACE</span><h2>Notifications</h2></div><button class="icon-button" aria-label="Close notifications" (click)="closeNotifications()">×</button></div>
  <button mat-button type="button" (click)="select('Notifications',true)">Open notifications workspace</button>
  <crm-notifications [token]="token()" [editable]="canWrite('NOTIFICATIONS')"/>
 </aside>
}
@if(timeline();as detail){
  <div class="modal-backdrop">
    <section class="panel modal contact-timeline-modal" role="dialog" aria-modal="true" aria-labelledby="contact-detail-title" cdkTrapFocus [cdkTrapFocusAutoCapture]="true" (keydown.escape)="closeTimeline()">
      <div class="table-toolbar">
        <div><span class="eyebrow">{{detail.kind==='customers'?'CUSTOMER PROFILE':'LEAD ACTIVITY'}}</span><h2 id="contact-detail-title">{{detail.label}}</h2></div>
        <button mat-button type="button" cdkFocusInitial (click)="closeTimeline()">Close</button>
      </div>
      @if(detail.kind==='customers'&&historyAllowed()){
       <div class="contact-detail-views" role="group" aria-label="Customer activity view">
        <button [attr.aria-pressed]="contactDetailView()==='timeline'" (click)="contactDetailView.set('timeline')">Purchase &amp; payment history</button>
        <button [attr.aria-pressed]="contactDetailView()==='work'" (click)="contactDetailView.set('work')">Notes &amp; tags</button>
       </div>
      }
      @if(detail.kind==='customers'&&contactDetailView()==='timeline'){
       <crm-customer-timeline [token]="token()" [customerId]="detail.contactId"/>
      }@else{
       <crm-contact-work [token]="token()" [editable]="canWrite(detail.kind==='leads'?'LEADS':'CUSTOMERS')" [kind]="detail.kind" [contactId]="detail.contactId"/>
      }
    </section>
  </div>
}
@if(editing()){<div class="modal-backdrop"><section class="panel modal" role="dialog" aria-modal="true" aria-label="Edit contact" cdkTrapFocus [cdkTrapFocusAutoCapture]="true" (keydown.escape)="close()"><div class="table-toolbar"><h2>{{draft.id?'Edit':'Create'}} {{selected()==='Leads'?'lead':'customer'}}</h2><button mat-button (click)="close()">Close</button></div><form (ngSubmit)="save()"><div class="fields">@for(field of fields();track field.key){<label>{{field.label}}@if(field.options){<select [name]="field.key" [ngModel]="draft[field.key]" (ngModelChange)="setField(field.key,$event)"><option value="">Select</option>@for(option of field.options;track option){<option [value]="option">{{option}}</option>}</select>} @else {<input [name]="field.key" [type]="field.type||'text'" [required]="field.key==='name'" [ngModel]="draft[field.key]" (ngModelChange)="setField(field.key,$event)">}</label>}</div><label>Notes<textarea name="notes" [(ngModel)]="draft.notes"></textarea></label>@if(error()){<p class="error" role="alert">{{error()}}</p>}<div class="form-actions"><button mat-button type="button" (click)="close()" [disabled]="busy()">Cancel</button><button mat-flat-button type="submit" [disabled]="busy()">Save record</button></div></form></section></div>}
</div>
}`})
class App {
 private http=inject(HttpClient);
 private readonly session=inject(SessionClient);
 readonly authReady=signal(false);
 readonly authError=signal('');
 readonly loginBusy=signal(false);
 readonly recovering=signal(false);
 readonly restrictions=signal<ReadonlySet<string>>(new Set());
 readonly customRole=signal<CustomRoleProfile|null>(null);
 readonly reportKinds=computed(()=>{const profile=this.customRole();return profile?allowedReportKinds(profile.permissions):null;});
 canRead(area:string){const p=this.customRole();return !p||(p.enabled&&!!p.permissions[area]);}
 canWrite(area:string){const p=this.customRole();return !p||(p.enabled&&p.permissions[area]==='WRITE');}
 historyAllowed(){return this.canRead('SALES')&&this.canRead('PAYMENTS');}
 contactWritable(){return this.canWrite(this.selected()==='Leads'?'LEADS':'CUSTOMERS');}
 workspaceVisible(label:string){return isWorkspaceVisible(this.role(),label,this.customRole());}
 writeAllowed(capability:string){return !this.restrictions().has(capability);}
 readonly recoveryNotice=signal('');
 recoveryCode=''; newPassword=''; authCode='';
 readonly logoutPending=signal(false);
 readonly logoutUnconfirmed=signal(false);
 token=signal(''); role=signal(''); userLabel=signal('');
 readonly notificationsOpen=signal(false);readonly notificationsAccessible=computed(()=>this.workspaceVisible('Notifications'));
 readonly leadView=signal<'list'|'board'>(readPreference('lead-view')==='board'?'board':'list');
 private readonly boardComponent=viewChild(LeadBoardComponent);
 private readonly globalSearch=viewChild(GlobalSearchComponent);
 private readonly injector=inject(Injector);
 readonly searchOpen=computed(()=>this.globalSearch()?.visible()??false);
 readonly conversionNotice=signal('');
 readonly timeline=signal<{kind:ContactKind;contactId:number;label:string;triggerId:string}|null>(null);
 readonly contactDetailView=signal<'timeline'|'work'>('timeline');
 readonly convertedLeads=signal<ReadonlyMap<number,number>>(new Map());
 readonly canApproveSalesOrders=canApproveSalesOrders;readonly canIssueInvoices=canIssueInvoices;readonly canManageCatalog=canManageCatalog;readonly canPostSales=canPostSales;readonly canPostSalesReturns=canPostSalesReturns;readonly canRecordSupplierSettlements=canRecordSupplierSettlements;readonly canRecordPayments=canRecordPayments; dark=signal(readPreference('theme')==='dark');compact=signal(readPreference('sidebar')==='compact');mobile=signal(false);query=signal('');selected=signal('Dashboard');error=signal('');busy=signal(false);loading=signal(false);editing=signal(false);records=signal<Contact[]>([]);total=signal(0);page=signal(0);draft:Contact={name:''};username='admin';password='';
 groups=[{name:'Overview',items:[{label:'Dashboard'},{label:'Business Intelligence'}]},{name:'Sales & relationships',items:[{label:'Leads'},{label:'Customers'},{label:'Sales'},{label:'Order Pipeline'},{label:'Tasks'}]},{name:'Operations',items:[{label:'Products'},{label:'Inventory'},{label:'Stock Tracking'},{label:'Warehouses'},{label:'Purchases'},{label:'Employees'}]},{name:'Finance',items:[{label:'Payments'},{label:'Supplier Settlements'},{label:'Bank Reconciliation'},{label:'Collections'},{label:'Invoices'},{label:'Sales Returns'},{label:'Expenses'},{label:'Budgets'},{label:'Profit Analytics'},{label:'Reports'}]},{name:'Administration',items:[{label:'Notifications'},{label:'Account security'},{label:'Administration'}]}].map(g=>({...g,items:g.items.map(i=>({...i,live:['Dashboard','Business Intelligence','Profit Analytics','Leads','Customers','Sales','Order Pipeline','Products','Inventory','Stock Tracking','Payments','Supplier Settlements','Bank Reconciliation','Collections','Sales Returns','Expenses','Budgets','Purchases','Reports','Administration','Tasks','Invoices','Employees','Warehouses','Notifications','Account security'].includes(i.label)}))}));
 filtered=computed(()=>{const q=this.query().toLowerCase();return this.groups.map(g=>({...g,items:g.items.filter(i=>this.workspaceVisible(i.label)&&(g.name+' '+i.label).toLowerCase().includes(q))})).filter(g=>g.items.length)});
 readonly inventoryProductFilter=signal<number|null>(null);
 readonly recordQuery=signal('');
 readonly contactFilter=signal<ContactFilter>({});
 readonly contactKind=computed<ContactKind>(()=>this.selected()==='Leads'?'leads':'customers');
 readonly hasContactFilter=computed(()=>Object.values(this.contactFilter()).some(value=>!!value?.trim()));
 readonly visibleRecords=computed(()=>{
  const q=this.recordQuery().trim().toLowerCase();const list=this.records();
  return q?list.filter(record=>[record.name,record.company,record.email,record.phone,record.segment,this.stageLabel(record.stage)].some(field=>field?.toLowerCase().includes(q))):list;
 });
 initials(value:string){return value.trim().split(/\s+/).filter(Boolean).slice(0,2).map(word=>Array.from(word)[0]).join('').toUpperCase()||'?';}
 stageLabel(value:string|undefined){return value?value.toLowerCase().replaceAll('_',' ').replace(/^./,c=>c.toUpperCase()):'—';}
 isContact=computed(()=>['Leads','Customers'].includes(this.selected()));
 fields=computed<Field[]>(()=>[{key:'name',label:'Name'},{key:'company',label:'Company'},{key:'email',label:'Email',type:'email'},{key:'phone',label:'Phone'},...(this.selected()==='Leads'?[{key:'stage',label:'Stage',options:['NEW','CONTACTED','QUALIFIED','PROPOSAL_SENT','NEGOTIATION','WON','LOST']},{key:'source',label:'Source'},{key:'priority',label:'Priority',options:['LOW','MEDIUM','HIGH']},{key:'assignee',label:'Assigned to'},{key:'followUp',label:'Follow-up date',type:'date'}] as Field[]:[{key:'gstNumber',label:'GST number'},{key:'address',label:'Address'},{key:'segment',label:'Segment'},{key:'rating',label:'Rating',type:'number'}] as Field[])]);
 currentGroup=computed(()=>this.groups.find(g=>g.items.some(i=>i.label===this.selected()))?.name??'WORKSPACE');
 description=computed(()=>{
   const lines:Record<string,string>={'Business Intelligence':'Monitor recorded trends and see the assumptions behind each estimate.','Profit Analytics':'Review profit trends and product, customer, and category breakdowns.',Leads:'Organize prospects and decide who to follow up with next.',Customers:'Maintain account details, contacts, and customer notes.',Tasks:'Follow up on leads and customers and track open work.',Products:'Manage catalog pricing, stock labels, and reorder settings.',Inventory:'Track stock entering, leaving, and moving between warehouses.','Stock Tracking':'Track lots and serials and record physical counts where permitted.',Warehouses:'Create storage locations and review stock balances by location.',Employees:'Maintain your team directory and attendance records.',Notifications:'Review alerts about stock, collections, and upcoming work.',Sales:'Post sales and record payments against them.','Order Pipeline':'Build quotes, track multiple product lines, and move orders through approval and delivery.',Payments:'Review and record payments against posted sales.','Supplier Settlements':'Review received-goods balances and manually record supplier payments and cash refunds.','Bank Reconciliation':'Import bank statement CSV entries and explicitly match them to recorded payments.',Collections:'Review outstanding invoice balances and record payment follow-ups.',Invoices:'Issue and review invoice balances for posted sales.','Sales Returns':'Review non-cash credits and authorized returns against uncollected sales.',Expenses:'Record operating expenses and review totals by period.',Budgets:'Set monthly expense caps and compare them with recorded spending.',Purchases:'Review supplier records and track purchase order receipts.',Reports:'Filter and export the records your role can access.'};
   return lines[this.selected()]??'See the current availability of this workspace.';
 });
 private epoch=0;
 private headers(){return new HttpHeaders({Authorization:'Bearer '+this.token()})}
 private endpoint(){return '/api/'+this.selected().toLowerCase()}
 workspaceHref(label:string){return '#/'+label.toLowerCase().replaceAll(' ','-');}
 private displayLocation(){
  const fragment=window.location.hash.toLowerCase();
  const found=this.groups.flatMap(group=>group.items).find(item=>this.workspaceHref(item.label)===fragment);
  return found&&this.workspaceVisible(found.label)?found.label:startingWorkspace(this.role(),this.customRole());
 }
 @HostListener('window:popstate') @HostListener('window:hashchange')
 restoreWorkspace(){
  if(!this.token())return;
  const target=this.displayLocation();
  if(target!==this.selected())this.select(target,true,false);
 }
 @HostListener('window:resize')
 closeDesktopOverlay(){if(window.innerWidth>850)this.closeMobile();}
 goTo(event:MouseEvent,label:string){
  if(event.button!==0||event.ctrlKey||event.metaKey||event.shiftKey||event.altKey)return;
  event.preventDefault();this.select(label,true);
 }
 showTimeline(contactId:number,label:string,triggerId:string){this.contactDetailView.set('timeline');this.timeline.set({kind:'customers',contactId,label,triggerId});}
 showContactWork(contactId:number,label:string,triggerId:string){this.contactDetailView.set('work');this.timeline.set({kind:this.contactKind(),contactId,label,triggerId});}
 setContactFilter(filter:ContactFilter){
  if(!this.isContact())return;
  const oldPath=contactDirectoryPath(this.contactKind(),0,this.contactFilter());
  const nextPath=contactDirectoryPath(this.contactKind(),0,filter);
  if(oldPath===nextPath&&this.page()===0&&!this.recordQuery())return;
  this.contactFilter.set(filter);this.recordQuery.set('');this.page.set(0);this.load();
 }
 closeTimeline(restore=true){
  const target=this.timeline();if(!target)return;this.timeline.set(null);
  if(restore&&this.contactDetailView()==='work'&&this.isContact()&&this.hasContactFilter())this.load(true);
  if(restore)requestAnimationFrame(()=>(document.getElementById(target.triggerId)??document.getElementById('workspace-content'))?.focus());
 }
 leadConverted(leadId:number,customerId:number){
  if(this.selected()!=='Leads')return;
  this.convertedLeads.update(current=>new Map(current).set(leadId,customerId));
  // Keep the existing table mounted while fetching the new version and Won stage.
  this.conversionNotice.set('Customer linked. You can open the customer timeline from this lead.');
  this.load(true);
  requestAnimationFrame(()=>document.getElementById('converted-lead-'+leadId)?.focus());
 }
 goHome(){this.select(startingWorkspace(this.role(),this.customRole()),true);}
 closeNotifications(restore=true){if(!this.notificationsOpen())return;this.notificationsOpen.set(false);if(restore)requestAnimationFrame(()=>document.getElementById('notification-trigger')?.focus());}
 toggleTheme(){this.dark.update(v=>!v);writePreference('theme',this.dark()?'dark':'light')}
 toggleCompact(){this.compact.update(v=>!v);writePreference('sidebar',this.compact()?'compact':'expanded');this.query.set('')}
 openMobile(){
  this.mobile.set(true);
  afterNextRender(()=>{if(this.mobile())document.querySelector<HTMLElement>('#sidebar-links .nav-search input')?.focus();},{injector:this.injector});
 }
 closeMobile(restore=false){
  if(!this.mobile())return;
  this.mobile.set(false);
  if(restore)afterNextRender(()=>{if(!this.mobile())document.getElementById('mobile-menu-trigger')?.focus();},{injector:this.injector});
 }
 skip(event:Event){event.preventDefault();document.getElementById('workspace-content')?.focus();}
 select(label:string,focus=false,saveLocation=true){if(!this.workspaceVisible(label))return;const href=this.workspaceHref(label);if(saveLocation&&window.location.hash!==href)window.history.pushState(null,'',href);this.epoch++;this.inventoryProductFilter.set(null);this.selected.set(label);this.closeMobile();this.closeNotifications(false);this.closeTimeline(false);if(this.searchOpen())this.globalSearch()?.close();this.editing.set(false);this.error.set('');this.conversionNotice.set('');this.recordQuery.set('');this.contactFilter.set({});this.records.set([]);this.page.set(0);this.total.set(0);this.loading.set(false);this.busy.set(false);if(this.isContact()&&!(label==='Leads'&&this.leadView()==='board'))this.load();if(focus)requestAnimationFrame(()=>document.getElementById('workspace-content')?.focus());}
 setLeadView(view:'list'|'board'){if(this.leadView()===view)return;this.epoch++;this.leadView.set(view);writePreference('lead-view',view);this.error.set('');this.contactFilter.set({});this.recordQuery.set('');this.page.set(0);if(view==='list')this.load();}
 load(keepVisible=false){if(!this.isContact())return;const e=++this.epoch;this.loading.set(!keepVisible);this.error.set('');this.http.get<{content:Contact[];totalElements:number}>(contactDirectoryPath(this.contactKind(),this.page(),this.contactFilter()),{headers:this.headers()}).subscribe({next:v=>{if(e!==this.epoch)return;this.records.set(v.content);this.total.set(v.totalElements);this.loading.set(false)},error:()=>{if(e!==this.epoch)return;this.error.set(keepVisible?'Customer linked. Refresh to fetch the updated lead stage.':'Unable to load records');this.loading.set(false)}})}
 move(n:number){this.recordQuery.set('');this.page.update(v=>Math.max(0,v+n));this.load()}
 open(record?:Contact){this.draft=record?{...record}:{name:'',stage:this.selected()==='Leads'?'NEW':undefined};this.error.set('');this.editing.set(true)}
 close(){if(!this.busy()){this.editing.set(false);this.error.set('')}}
 setField(key:keyof Contact,value:string|number|null){Object.assign(this.draft,{[key]:value===''?null:value})}
 save(){if(this.busy())return;const e=this.epoch;const url=this.endpoint();const body={...this.draft};this.busy.set(true);this.error.set('');const request=body.id?this.http.put(url+'/'+body.id,body,{headers:this.headers()}):this.http.post(url,body,{headers:this.headers()});request.subscribe({next:()=>{if(e!==this.epoch)return;this.busy.set(false);this.editing.set(false);const board=this.boardComponent();if(board)board.load();else this.load()},error:err=>{if(e!==this.epoch)return;this.busy.set(false);this.error.set(err.status===409?'Record changed. Close and reload before editing.':'Unable to save. Check required fields and values.')}})}
 remove(record:Contact){if(!record.id||!confirm('Delete '+record.name+'?'))return;const e=this.epoch;this.http.delete(this.endpoint()+'/'+record.id,{headers:this.headers()}).subscribe({next:()=>{if(e===this.epoch)this.load()},error:()=>{if(e===this.epoch)this.error.set('Unable to delete record')}})}
 constructor(){
   this.session.connect(info=>this.applySession(info),()=>this.authReady.set(true));
 }
 private applySession(info:SessionInfo|null){
   if(!info){
     const wasSignedIn=!!this.token();
     this.clearWorkspaceSession();
     if(wasSignedIn&&!this.logoutPending())this.authError.set('Your session ended. Sign in again.');
     return;
   }
   const workspaceChanged=!this.token()||this.role()!==info.role||this.userLabel()!==info.username;
   if(workspaceChanged&&this.token())this.clearWorkspaceSession();
   const incomingRole=info.customRole??null;
   const profileChanged=JSON.stringify(this.customRole())!==JSON.stringify(incomingRole);
   this.customRole.set(incomingRole);
   this.token.set(info.token);this.role.set(info.role);this.userLabel.set(info.username);
   this.http.get<string[]>('/api/auth/write-restrictions',{headers:this.headers()}).subscribe({
     next:rows=>{if(this.token()===info.token)this.restrictions.set(new Set(rows));},
     error:()=>{if(this.token()===info.token)this.restrictions.set(new Set());}
   });
   this.authError.set('');this.logoutUnconfirmed.set(false);
   if(workspaceChanged || profileChanged || !this.workspaceVisible(this.selected()))this.select(this.displayLocation());
 }
 login(){
   if(!this.authReady()||this.loginBusy()||this.logoutPending())return;
   this.authError.set('');this.loginBusy.set(true);
   this.recoveryNotice.set('');
   this.session.login(this.username,this.password,this.authCode.trim()).subscribe({
     next:info=>{this.password='';this.authCode='';this.loginBusy.set(false);this.applySession(info);},
     error:e=>{
       this.loginBusy.set(false);
       this.authError.set(e.status===401?'Check your username, password, and authenticator code if enrolled.':e.status===429?'Too many attempts. Wait before trying again.':e.status===0?'The server is unreachable. Check your connection.':'Unable to sign in. Try again.');
     }
   });
 }
 toggleRecovery(open:boolean){
   this.authError.set('');this.recoveryNotice.set('');this.password='';this.authCode='';
   this.recoveryCode='';this.newPassword='';this.recovering.set(open);
 }
 recoverPassword(){
   if(this.loginBusy()||!this.recovering())return;
   this.loginBusy.set(true);this.authError.set('');
   const input={username:this.username.trim(),code:this.recoveryCode.trim(),password:this.newPassword};
   this.newPassword='';
   this.http.post<void>('/api/auth/password-recovery',input,{headers:{'X-CRM-Session-Request':'1'}}).subscribe({
     next:()=>{this.loginBusy.set(false);this.toggleRecovery(false);this.recoveryNotice.set('Password reset. Sign in with your new password.');},
     error:e=>{this.loginBusy.set(false);this.authError.set(e.status===429?'Too many attempts. Wait before retrying.':'Could not reset the password. Verify your recovery code and password requirements.');}
   });
 }
 logout(){
   if(this.logoutPending())return;
   this.logoutPending.set(true);this.authError.set('');
   this.session.logout().subscribe({
     next:()=>{this.logoutPending.set(false);this.logoutUnconfirmed.set(false);this.authError.set('');},
     error:()=>{
       this.logoutPending.set(false);this.logoutUnconfirmed.set(true);
       this.authError.set('Signed out in this browser tab, but server sign-out could not be confirmed. Retry before leaving a shared device.');
     }
   });
 }
 private clearWorkspaceSession(){
   this.epoch++;this.token.set('');this.role.set('');this.userLabel.set('');this.restrictions.set(new Set());this.customRole.set(null);
   this.closeNotifications(false);this.closeTimeline(false);
   this.convertedLeads.set(new Map());this.conversionNotice.set('');this.contactFilter.set({});this.inventoryProductFilter.set(null);
   this.selected.set('Dashboard');this.records.set([]);this.total.set(0);this.page.set(0);
   this.recordQuery.set('');this.query.set('');this.loading.set(false);this.editing.set(false);
   this.mobile.set(false);this.busy.set(false);this.error.set('');this.password='';
 }
}
bootstrapApplication(App,{providers:[provideHttpClient(),provideStore()]}).catch(console.error);
