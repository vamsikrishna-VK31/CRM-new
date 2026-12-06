# Cash-only CRM verification checklist

Baseline: main at b63d012, whose five CI checks passed. This review traces agreed features
through the existing workspaces, services, and test coverage. It does not certify every
workflow or a production installation.

| Area | Implemented scope | Evidence to run or inspect |
| --- | --- | --- |
| Leads, customers, tasks | Pipeline, conversion, customer history, notes, follow-ups, tags and saved views | LeadBoard, ContactWork and Task integration suites |
| Catalog and inventory | Price/cost/tax history, product lookup, warehouses, receipts, transfers, counts, lots and serials, returns and alerts | Catalog, Warehouse, StockTracking and TrackedSales suites; browser price-history check |
| Suppliers and purchasing | Purchase orders, partial receipts, linked returns, supplier invoice references and manual settlements | PurchaseFlow and TrackedPurchaseReceipt suites |
| Sales and ordinary billing | Quotes, approvals, partial delivery, posted sales, consolidated and ordinary invoice PDFs | SalesOrderWorkflow, InvoiceService and InvoicePdf suites; browser PDF download |
| Cash and collections | Record cash only; download receipts; outstanding and aging; report ranges and exports | Report and Collections suites; browser cash flow; PostgreSQL receipt recovery |
| Expenses, staff, insights and reports | Expense and budget records; staff/attendance/assignments; KPI, profit and report filters | ExpenseService, Budget, Staff, Dashboard, FinanceAnalytics and Report suites |
| Workspace and access | Local sign-in, fixed roles with additional restrictions, sessions, in-app reminders, responsive navigation and role-filtered search | AccountProtection, Access, SessionLifecycle, WorkflowReminders and GlobalSearch suites; browser keyboard checks |

## Changes from this review

- Invoices show a mobile card with the amount due and cash/PDF buttons visible without sideways
  scrolling; the desktop table keeps its detail. These surfaces use the same actions and permissions.
- Retrying a cash entry with the same posted sale, amount and receipt reference returns the original
  receipt even if the sale is fully paid. Reusing a reference for different details is rejected; a
  receipt is counted once. Keep the same reference when retrying after a connection error.
- No data migration or external service is required for either change.

## Release boundaries

- No email/SMS, bank feeds, online payment, organization SSO or statutory e-invoicing is required
  under the agreed scope. The application records cash, not payment transfers. Existing history
  remains available.
- Inventory valuation uses catalog cost rather than inventory cost layers. Cash receipts are not
  a cash drawer reconciliation or an accounting ledger. Forecasts and trend comparisons require
  recorded history. The invoice PDF's non-Western font coverage remains limited; test actual
  billing names and addresses before rollout.
- Verify the seller profile with sample invoices, roles with representative users, and protected
  delivery behind TLS in an authorized staging environment. Rehearse migration, actual backup
  recovery, reconciliation and rollback, then check alerting, load, mobile hardware and assistive
  technology. See the [production runbook](production-runbook.md).

## Do not infer these from the checklist

- In-app reminders cover configurable built-in rules; there is no general workflow designer.
- Fixed roles with restrictions are not a fully custom role/permission model. The current release
  is designed for a single business per deployment.
- The Angular shell uses signals and RxJS, with Node-run unit tests and Playwright browser
  checks. The original NgRx and Karma/Jasmine tooling request is not implemented as described.
  Do not rewrite working views just to claim tooling parity.
- A browser smoke test does not validate production load, a real iPhone, or assistive technology.
