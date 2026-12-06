# CRM-New implementation and release status

This change is an upgrade to the existing private GitHub repository. It preserves the working
contact, catalog, stock, sale, payment, and expense data models and APIs. It is not a rewrite.

## Delivered in this increment

| Area | Verified implementation boundary |
| --- | --- |
| Owner dashboard | Date ranges, matched-period KPIs where a valid comparison exists, revenue/profit and collection/expense series, lead funnel, top products, outstanding customer balances, invoice count, stock risks, recent business events and rule-based alerts. Values come from persisted records. No historical customer series without creation dates. |
| Workspace UI | Responsive premium light/dark shell, persistent preferences, module links with browser navigation, role-aware affordances, accessible focus management and dashboard chart table fallback. |
| Leads and tasks | Existing directory retained; bounded Kanban, versioned stage changes, one-time linked lead conversion and customer purchase/payment timeline; follow-up tasks with overdue filtering, completion and reopening. |
| Inventory and purchasing | Existing product and ledger writes retained; batched catalog balances, warehouse registry and real stock balances, vendor directory, multi-line draft/ordered/received purchase orders, atomic receipt and linked supplier returns using the existing stock ledger. Returns do not record vendor refunds. |
| Sales pipeline | Multi-line quotation, approval, order, cancellation before delivery and atomic delivery using the current sales ledger. Quoted price changes require re-quoting; the current invoicing model remains one invoice per posted sale line. |
| Invoices | One numbered invoice per posted sale, immutable totals and derived paid/outstanding status based on the existing payment ledger, plus an internal invoice-summary PDF. No statutory e-invoicing. |
| Workspace search | Bounded, role-filtered results from readable CRM records; opens the relevant workspace. |
| Budget planning | Monthly expense targets by category with booked actuals and remaining/spent summary. No forecasting. |
| Reports | Real sales, inventory, profit, customer, payment and expense reports with bounded pagination and CSV, XLSX and PDF export; employee attendance report restricted by role. |
| Employees | Paged directory, department, active state and editable attendance. |
| Notifications | In-app current risk alerts and per-account read status. No email, SMS, or background delivery. |
| Administration | Persistent role-scoped accounts, account version revocation, issuer/audience validation, BCrypt, in-process login throttling and read-only access-change audit. |
| Deployment foundations | Lockfile and CI test/build, local Compose example, PostgreSQL Flyway schema and indexes, and a PostgreSQL migration-validation CI job. |

## Remaining feature work

- Editable/versioned formal quotations, independent approval rules, sales discounts, returns, refunds and partial delivery.
- Statutory GST/e-invoices, multi-line consolidated invoices, credit notes, collection workflows, bank reconciliation and gateway integrations.
- Partial goods receipts and vendor settlement, including purchase-return credits and refunds.
- Lot/batch, serial and expiry tracking; barcode scanning; cycle counting and cost-layer valuation.
- Communication timeline, assignment and performance workflows, tagging and saved views, detailed permissions, notification scheduling and retries.
- Complete cash-flow accounting, history for customer growth, independently validated forecasting and a calibrated business health score.
- Full routing/service consolidation, reliable browser session renewal, reset/recovery and MFA/SSO. Current
  bearer tokens are in memory and intentionally not put in local storage.

## Required before a production rollout

1. Decide organization/tenant isolation policy. This build does not support multiple isolated businesses
   in one deployment. Review employee and customer privacy, access grants, audit retention and tested
   backup/restore.
2. Run migration/restore rehearsal against a snapshot and explicitly validate existing balances.
   Flyway migrations are for an empty PostgreSQL schema; H2 data migration is a distinct job.
3. Validate TLS, secrets/key rotation/revocation, shared and ingress login throttling, monitoring,
   health checks, load and secure export behavior. Limit database grants and keep the application offline
   until acceptance checks are signed off.
4. Meet accessibility targets with assistive technology; add CI browser and migration gates and require
   passing reviews/checks on main. Docker example is local; validate image pipeline and pinned digests
   before production. Review the resolved chart library's licensing before commercial deployment:
   [ApexCharts license terms](https://apexcharts.com/license/).
5. Treat stock valuation as current catalog unit cost × on-hand quantity, not FIFO or official accounting.
   Revenue excludes tax; net profit subtracts recorded cost and booked operating expense. Recorded
   receipts and booked expenses are shown separately, not characterized as complete cash flow.
