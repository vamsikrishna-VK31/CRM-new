# CRM-New implementation and release status

This change is an upgrade to the existing private GitHub repository. It preserves the working
contact, catalog, stock, sale, payment, and expense data models and APIs. It is not a rewrite.

## Delivered in this increment

| Area | Verified implementation boundary |
| --- | --- |
| Owner dashboard | Date ranges, matched-period KPIs where a valid comparison exists, revenue/profit and collection/expense series, lead funnel, top products, outstanding customer balances, invoice count, stock risks, recent business events and rule-based alerts. Values come from persisted records. No historical customer series without creation dates. |
| Workspace UI | Responsive premium light/dark shell, persistent preferences, module links with browser navigation, role-aware affordances, accessible focus management and dashboard chart table fallback. |
| Leads and tasks | Existing directory retained; bounded Kanban by stage, stage changes respecting optimistic versions; linked follow-up tasks with due date, overdue filtering, completion and reopening. |
| Inventory and purchasing | Existing product and ledger writes retained; batched catalog balances, warehouse registry and real stock balances, vendor directory, multi-line draft/ordered/received purchase orders and atomic receipt into the existing stock ledger. |
| Invoices | One numbered invoice per posted sale, immutable totals and derived paid/outstanding status based on the existing payment ledger. |
| Reports | Real sales, inventory, profit, customer, payment and expense reports with bounded pagination and CSV, XLSX and PDF export; employee attendance report restricted by role. |
| Employees | Paged directory, department, active state and editable attendance. |
| Notifications | In-app current risk alerts and per-account read status. No email, SMS, or background delivery. |
| Administration | Persistent role-scoped accounts, account version revocation, issuer/audience validation, BCrypt, in-process login throttling and read-only access-change audit. |
| Deployment foundations | Lockfile and CI test/build, local Compose example, PostgreSQL Flyway schema and indexes, schema validation profile. |

## Remaining feature work

- Full quote → approval → multi-line order → delivery pipeline, discounts, returns and refunds.
- Statutory GST/e-invoices, PDF invoices, credit notes, due-date collections workflow, bank reconciliation and gateway integrations.
- Purchase returns, partial goods receipts and vendor settlement.
- Lot/batch, serial and expiry tracking; barcode scanning; cycle counting and cost-layer valuation.
- Lead conversion, immutable customer communication timeline, assignment and performance workflows,
  organization-wide search/tags/saved views, custom permissions, notification scheduling and retries.
- Budgets, complete cash-flow accounting, history for customer growth, independently validated forecasting and a calibrated business health score.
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
