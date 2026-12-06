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
export function isWorkspaceVisible(role:string,workspace:string){return access[workspace]?.includes(role)??false}
export function canPostSales(role:string){return relationship.includes(role)}
export function canApproveSalesOrders(role:string){return core.includes(role)}
export function canRecordSupplierSettlements(role:string){return financeWrite.includes(role)}
export function canRecordPayments(role:string){return finance.includes(role)}
export function canIssueInvoices(role:string){return financeWrite.includes(role)}
export function canPostSalesReturns(role:string){return financeWrite.includes(role)}
export function canManageCatalog(role:string){return stock.includes(role)}
export function startingWorkspace(role:string){return isWorkspaceVisible(role,'Dashboard')?'Dashboard':isWorkspaceVisible(role,'Leads')?'Leads':isWorkspaceVisible(role,'Inventory')?'Inventory':'Dashboard'}
