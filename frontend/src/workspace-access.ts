import type { CustomRoleProfile, PermissionGrants } from './session-client';
const workspaceArea: Record<string,string> = {
 Dashboard:'DASHBOARD', Reports:'REPORTS', Invoices:'INVOICES', Payments:'PAYMENTS',
 'Bank Reconciliation':'RECONCILIATION', 'Supplier Settlements':'SUPPLIER_SETTLEMENTS', Collections:'COLLECTIONS',
 'Sales Returns':'SALES_RETURNS', Expenses:'EXPENSES', Budgets:'BUDGETS', Leads:'LEADS',
 Customers:'CUSTOMERS', Tasks:'TASKS', 'Order Pipeline':'ORDERS', Sales:'SALES', Products:'PRODUCTS',
 Inventory:'INVENTORY', Purchases:'PURCHASES', Warehouses:'INVENTORY', 'Stock Tracking':'INVENTORY',
 'Business Intelligence':'ANALYTICS', 'Profit Analytics':'ANALYTICS', Employees:'EMPLOYEES', Notifications:'NOTIFICATIONS',
};
const reportArea: Record<string,string> = {
 sales:'SALES', invoices:'INVOICES', inventory:'INVENTORY', profit:'ANALYTICS', customers:'CUSTOMERS',
 payments:'PAYMENTS', 'cash-receipts':'PAYMENTS', expenses:'EXPENSES', employees:'EMPLOYEES',
};
export function allowedReportKinds(grants:PermissionGrants){
 return new Set(Object.entries(reportArea).filter(([,area])=>!!grants[area]).map(([kind])=>kind));
}
const core=['SUPER_ADMIN','BUSINESS_OWNER','MANAGER'];
const finance=[...core,'ACCOUNTANT'];
const financeWrite=['SUPER_ADMIN','BUSINESS_OWNER','ACCOUNTANT'];
const relationship=[...core,'SALES_EXECUTIVE'];
const stock=[...core,'INVENTORY_MANAGER'];
const access:Record<string,readonly string[]>={
 Dashboard:finance, Reports:finance, Invoices:finance, Payments:finance, 'Bank Reconciliation':finance, 'Supplier Settlements':finance, Collections:finance, 'Sales Returns':finance, Expenses:finance, Budgets:finance,
 Leads:relationship, Customers:relationship, Tasks:relationship, 'Order Pipeline':relationship, Sales:[...relationship,'ACCOUNTANT'],
 Products:[...stock,'ACCOUNTANT','SALES_EXECUTIVE'], Inventory:stock, Purchases:stock, Warehouses:stock, 'Stock Tracking':stock,
 'Account security':[...core,'SALES_EXECUTIVE','INVENTORY_MANAGER','ACCOUNTANT'],
 Administration:['SUPER_ADMIN'], 'Business Intelligence':finance, 'Profit Analytics':finance,
 Employees:core, Notifications:core,
};
export function isWorkspaceVisible(role:string,workspace:string,custom:CustomRoleProfile|null=null){
 if(!access[workspace]?.includes(role))return false;
 if(!custom || workspace==='Account security')return true;
 if(!custom.enabled || !custom.permissions[workspaceArea[workspace]])return false;
 if(workspace==='Reports')return allowedReportKinds(custom.permissions).size>0;
 if(workspace==='Stock Tracking')return !!custom.permissions['PRODUCTS'];
 return true;
}
export function canPostSales(role:string){return relationship.includes(role)}
export function canApproveSalesOrders(role:string){return core.includes(role)}
export function canRecordSupplierSettlements(role:string){return financeWrite.includes(role)}
export function canRecordPayments(role:string){return finance.includes(role)}
export function canIssueInvoices(role:string){return financeWrite.includes(role)}
export function canPostSalesReturns(role:string){return financeWrite.includes(role)}
export function canManageCatalog(role:string){return stock.includes(role)}
export function startingWorkspace(role:string,custom:CustomRoleProfile|null=null){
 if(custom)return Object.keys(workspaceArea).find(workspace=>isWorkspaceVisible(role,workspace,custom))??'Account security';
 return isWorkspaceVisible(role,'Dashboard')?'Dashboard':isWorkspaceVisible(role,'Leads')?'Leads':isWorkspaceVisible(role,'Inventory')?'Inventory':'Dashboard';
}
