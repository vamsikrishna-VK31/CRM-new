import test from 'node:test';
import assert from 'node:assert/strict';
import { deltaLabel, rupees, shortDate, totals } from '../src/dashboard-data.ts';

test('missing values do not look like real zero balances', () => {
 assert.equal(rupees(null),'Unavailable');
 assert.equal(rupees(undefined),'Unavailable');
 assert.equal(rupees(0),'₹0');
 assert.equal(rupees(120000),'₹1,20,000');
 assert.equal(rupees(Number.NaN),'Unavailable');
});
test('comparisons label zero and signed changes without inventing a baseline', () => {
 assert.equal(deltaLabel(null),null);
 assert.equal(deltaLabel(0),'0%');
 assert.equal(deltaLabel(12.25),'+12.3%');
 assert.equal(deltaLabel(-6.27),'-6.3%');
});
test('period totals are independent of which chart tab is open', () => {
 const rows=[
  {date:'2026-12-01',revenue:300,grossProfit:200,netProfit:125,collections:120,orders:3,expenses:75,stockDelta:1},
  {date:'2026-12-02',revenue:10,grossProfit:5,netProfit:-15,collections:64,orders:1,expenses:20,stockDelta:0},
 ];
 assert.deepEqual(totals(rows),{revenue:310,netProfit:110,collections:184,orders:4,expenses:95});
 assert.deepEqual(totals([]),{revenue:0,netProfit:0,collections:0,orders:0,expenses:0});
});
test('uses the workspace timezone for reporting dates', () => {
 assert.match(shortDate('2026-12-05T23:59:59Z'),/6 Dec/);
 assert.equal(shortDate('bad'),'Date unavailable');
});

test('workspace defaults and mutation affordances follow assigned roles', async () => {
 const {startingWorkspace,isWorkspaceVisible,canManageCatalog,canRecordPayments,canPostSales,canIssueInvoices,canApproveSalesOrders,canPostSalesReturns}=await import('../src/workspace-access.ts');
 assert.equal(startingWorkspace('SALES_EXECUTIVE'),'Leads');
 assert.equal(startingWorkspace('INVENTORY_MANAGER'),'Inventory');
 assert.equal(startingWorkspace('ACCOUNTANT'),'Dashboard');
 assert.equal(isWorkspaceVisible('ACCOUNTANT','Administration'),false);
 assert.equal(isWorkspaceVisible('MANAGER','Invoices'),true);
 assert.equal(canManageCatalog('ACCOUNTANT'),false);
 assert.equal(canPostSales('ACCOUNTANT'),false);
 assert.equal(isWorkspaceVisible('SALES_EXECUTIVE','Order Pipeline'),true);
 assert.equal(isWorkspaceVisible('ACCOUNTANT','Order Pipeline'),false);
 assert.equal(isWorkspaceVisible('ACCOUNTANT','Sales'),true);
 assert.equal(canApproveSalesOrders('MANAGER'),true);
 assert.equal(isWorkspaceVisible('MANAGER','Sales Returns'),true);
 assert.equal(canPostSalesReturns('MANAGER'),false);
 assert.equal(canPostSalesReturns('ACCOUNTANT'),true);
 assert.equal(isWorkspaceVisible('ACCOUNTANT','Collections'),true);
 assert.equal(isWorkspaceVisible('ACCOUNTANT','Bank Reconciliation'),true);
 assert.equal(isWorkspaceVisible('SALES_EXECUTIVE','Bank Reconciliation'),false);
 assert.equal(isWorkspaceVisible('INVENTORY_MANAGER','Stock Tracking'),true);
 assert.equal(isWorkspaceVisible('SALES_EXECUTIVE','Stock Tracking'),false);
 assert.equal(canApproveSalesOrders('SALES_EXECUTIVE'),false);
 assert.equal(isWorkspaceVisible('ACCOUNTANT','Budgets'),true);
 assert.equal(isWorkspaceVisible('INVENTORY_MANAGER','Budgets'),false);
 assert.equal(canRecordPayments('ACCOUNTANT'),true);
 assert.equal(canIssueInvoices('ACCOUNTANT'),true);
 assert.equal(canIssueInvoices('MANAGER'),false);
});

test('sparklines show only real variation and preserve left-to-right order', async () => {
 const {relativeTrendPoints}=await import('../src/dashboard-data.ts');
 assert.equal(relativeTrendPoints([]),null);
 assert.equal(relativeTrendPoints([2,2]),null);
 assert.equal(relativeTrendPoints([0,NaN]),null);
 assert.equal(relativeTrendPoints([5,-5,5]),'3.0,4.0 36.0,28.0 69.0,4.0');
});

test('supplier settlement access is finance-only and manager is read-only', async () => {
 const {isWorkspaceVisible,canRecordSupplierSettlements}=await import('../src/workspace-access.ts');
 for(const role of ['SUPER_ADMIN','BUSINESS_OWNER','ACCOUNTANT']){
  assert.equal(isWorkspaceVisible(role,'Supplier Settlements'),true);
  assert.equal(canRecordSupplierSettlements(role),true);
 }
 assert.equal(isWorkspaceVisible('MANAGER','Supplier Settlements'),true);
 assert.equal(canRecordSupplierSettlements('MANAGER'),false);
 for(const role of ['INVENTORY_MANAGER','SALES_EXECUTIVE','']){
  assert.equal(isWorkspaceVisible(role,'Supplier Settlements'),false);
  assert.equal(canRecordSupplierSettlements(role),false);
 }
});
test('custom profiles reveal only permitted workspaces and matching reports', async () => {
 const {allowedReportKinds,isWorkspaceVisible,startingWorkspace}=await import('../src/workspace-access.ts');
 const reader={name:'Lead observer',enabled:true,permissions:{LEADS:'READ',INVOICES:'WRITE'}};
 assert.equal(startingWorkspace('SALES_EXECUTIVE',reader),'Leads');
 assert.equal(isWorkspaceVisible('SALES_EXECUTIVE','Customers',reader),false);
 assert.equal(isWorkspaceVisible('SALES_EXECUTIVE','Invoices',reader),false);
 assert.equal(startingWorkspace('SALES_EXECUTIVE',{...reader,enabled:false}),'Account security');
 const reports={name:'Cash reports',enabled:true,permissions:{REPORTS:'READ',PAYMENTS:'READ'}};
 assert.equal(isWorkspaceVisible('ACCOUNTANT','Reports',reports),true);
 assert.deepEqual([...allowedReportKinds(reports.permissions)],['payments','cash-receipts']);
 assert.equal(isWorkspaceVisible('ACCOUNTANT','Reports',{...reports,permissions:{REPORTS:'READ'}}),false);
});
