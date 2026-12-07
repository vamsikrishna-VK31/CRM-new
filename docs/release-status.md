# CRM-New implementation and release status

This change is an upgrade to the existing private GitHub repository. It preserves the working
contact, catalog, stock, sale, payment, and expense data models and APIs. It is not a rewrite.

## Delivered in this increment

| Area | Verified implementation boundary |
| --- | --- |
| Owner dashboard | Date ranges, matched-period KPIs where a valid comparison exists, revenue/profit and collection/expense series, lead funnel, top products, outstanding customer balances, invoice count, stock risks, recent business events and rule-based alerts. Values come from persisted records. No historical customer series without creation dates. |
| Workspace UI | Responsive premium light/dark shell, persistent preferences, module links with browser navigation, role-aware affordances, accessible focus management and dashboard chart table fallback. |
| Leads and tasks | Existing directory retained; bounded Kanban, versioned stage changes, one-time linked lead conversion, purchase/payment history, manually recorded communications, contact tags and per-user saved views; follow-up tasks with overdue filtering, completion and reopening. |
| Inventory and purchasing | Existing product and ledger writes retained; batched catalog balances, warehouse registry and real stock balances, vendor directory, multi-line purchase orders with partial, retry-safe linked receipts, receipt history, and returns against quantities received. Opt-in lot and serial records use the same stock ledger. Purchase receipt intake accepts explicit registered allocations at an active registered warehouse; order delivery issues selected in-stock identities and preserves movement references. Physical counts cover untracked goods. Supplier and customer returns keep links to the actual inbound and outbound stock movements. Direct tracked sales and returns retain their original identity and movement links. Audited identity counts and quarantine custody are supported. Camera lookup has manual/barcode keyboard fallback. |
| Sales pipeline | Multi-line quotations with immutable revisions and line discounts, approval pinned to the reviewed revision, configurable amount escalation, author/reviewer separation, and two distinct reviewers for opted-in escalated quotes, order, cancellation before delivery, full delivery, and retry-safe partial shipments with per-shipment sale IDs, and manager-only closure of the undelivered remainder. Posted discounts flow through sales, invoices and credits; invoices can group multiple posted sale lines for one customer. |
| Sales credits and collections | Eligible sales can be returned to their original warehouse with an immutable internal credit against the uncollected balance. Tracked customer returns require their original delivery lots or serials; expired lots and mismatched serial histories cannot be restocked. Memo amounts reduce invoice and customer balances without changing booked cash. Collections has aging and assigned internal follow-ups. An external refund already sent can be recorded, without executing a payment or creating a statutory credit note. |
| Invoices | One numbered invoice per posted sale or eligible same-customer group, immutable totals and derived paid/outstanding status based on the existing payment ledger, plus a standard invoice PDF with issue-time document details. Invoice report shows original totals, credits, recorded receipts and current outstanding. No statutory e-invoicing. |
| Business intelligence | Net sales and original COGS adjusted by dated credits, product, customer and current-category profitability, matched comparisons, receipts vs booked expenses. A simple three-closed-month projection is shown only with sufficient recorded history and is not a prediction guarantee. Forecasts include holdout error when enough history exists. Business health scores four disclosed measures when all are supported. Recorded cash movements and dated customer growth report their coverage. |
| Workspace search | Bounded, role-filtered results from readable CRM records; opens the relevant workspace. |
| Budget planning | Monthly expense targets by category with booked actuals and remaining/spent summary. No forecasting. |
| Reports | Real sales, inventory, profit, customer, payment and expense reports with bounded pagination and CSV, XLSX and PDF export; employee attendance report restricted by role. |
| Employees | Paged directory, department, active state, editable attendance and role-scoped assignments for leads and pipeline records. Historical release and completion evidence is retained since capture; missing older data is not inferred. |
| Supplier settlement | Manual payments sent and cash refunds received against pre-tax received goods value. Linked supplier returns adjust the due amount or create supplier credit; manual multi-order allocation, supplier invoice evidence and exact debit matching, not live bank action or statutory supplier accounting. |
| Reconciliation | Import a bounded CSV of incoming credits, then manually link each to one exact recorded non-cash payment. Versioned matching and unlinking are audited and do not edit payment records or move money. |
| Notifications | In-app risk alerts and configurable built-in rules with individual read status. Owners can also combine supported triggers, conditions and internal actions, and review the rule's run history. No email or SMS delivery. |
| Administration | Persistent accounts, reusable template-bounded custom roles, account version revocation, issuer/audience validation, BCrypt, in-process login throttling, read-only access-change audit, rotating HttpOnly browser sessions with replay checks, persisted revocation, one-time administrator-assisted password recovery, optional authenticator MFA, and further restrictions for sensitive role actions. |
| Deployment foundations | Lockfile and CI test/build, local Compose example, PostgreSQL Flyway schema and indexes, a PostgreSQL migration-validation CI job, private app health probes, and a [production runbook](production-runbook.md). |

## Product price history

Products show a read-only price history for catalog managers. It captures the old and new selling
price, unit cost, and tax rate with the editor, timestamp, and product version. It starts on upgrade
and does not reconstruct earlier catalog prices or change prior quotations, posted sales or invoices.

## Customer-readable invoice PDFs

New bills retain the seller and buyer names and addresses, named items and SKU, and original
posted unit prices, discounts, subtotal and tax. Configure the seller identity before issuing
bills for customers. Earlier bills show their original totals but do not infer missing party
or item details. The document uses bundled fonts for Latin, Telugu and Devanagari and marks
unsupported glyphs rather than altering source snapshots. This is a standard invoice PDF, not a
statutory GST e-invoice.

Search issued bills by number, sale reference or captured buyer name, and filter to outstanding
or overdue balances. Search and balance filtering apply before pagination.

## Custom access and workflows

Super admins can create roles from existing business templates and select read or write access per
module. Unselected and unclassified resources remain closed; existing sensitive-action controls
still apply. An assigned role is checked at the server and UI navigation reflects its scope.

Owners and super admins can add and pause custom in-app workflows on scheduled task due,
lead follow-up, new customer, and new order signals. Rules have a supported business condition,
an in-app action and a persistent history. New rules don't rewrite existing activity or historical
records, and don't contact external services.

## Customer cash billing

Record cash already received directly from an issued invoice or the Sales and Payments views. On a
consolidated bill, pick the unpaid posted sale the cash is for. The posted sale's balance caps the
entry; payment history and invoice status refresh after recording. New customer payment records
accept cash only. Earlier payment methods and amounts remain visible and unchanged in history.
The Payments screen can download an internal cash receipt PDF for a recorded cash entry; it does
not charge the customer, send messages, or replace any invoice or tax document.
Reports > Cash receipts shows the total and count of recorded customer cash for selected IST dates
(default: today). The totals cover all pages and exclude refunds, expenses, opening cash, and
non-cash payments. Exports contain the matching receipt rows. This is not a cash drawer closing or
cash-flow ledger.
External email, SMS, and banking are outside the
current deployment scope. The optional historic sandbox and reconciliation code are not live integrations.

## Remaining work and external boundaries

See [scope and release checklist](scope-verification.md) for the feature map and remaining sign-off.

See the [cash-only CRM verification checklist](cash-crm-checklist.md) for workflow coverage and local rollout boundaries.

See the [combined release acceptance checklist](next-release-acceptance.md) for exactly what is
included, what has data-history limitations, and what requires an approved provider, policy or
production environment. No live GST, banking, payment execution, SSO or external notification
integration is enabled. Internal finance records are not tax compliance or a full accounting ledger.
Cost-layer valuation and release from quarantine need approved accounting/quality policies.
Further routing and service consolidation, multi-business isolation if required, and real staging
acceptance remain separate from feature implementation.

## Integration notes

- A tracked purchase receipt requires explicit registered lot/serial allocations per tracked line.
  The old bulk-receive endpoint is still available for untracked goods, and rejects tracked lines.
  Order delivery requires the exact lot or serial quantities from the order warehouse and keeps the
  per-identity stock movement links; expired lots cannot be selected for order delivery.
- Order Pipeline > Record shipment posts only the selected units. Each shipment has an exact-retry
  reference, its own posted sale IDs, and original movement links for tracked items. The approved
  quote's total discount and tax are split cumulatively, preserving the exact quote totals once
  fully delivered. Previously delivered orders still use their original sale IDs.
  Full cancellation is blocked once a shipment has posted. Managers, owners, and administrators
  can instead choose **Close undelivered units** on a partially delivered order. The API requires
  the last reviewed order version and a reason; it records separate cancelled quantities and
  unbilled quote values without editing posted stock, sales, invoices, or payments. The terminal
  `SHORT_CLOSED` state cannot accept new shipments; exact retries of previously posted
  shipments or the original closure remain safe. Existing shipment and invoice history remains usable.
- Tracked supplier returns require an explicit original receipt allocation from the same purchase
  and product. The quantity cannot exceed either the allocation's unused units or the current
  stock at the purchase warehouse. The return reduces supplier goods cost; it does not move cash.
- Supplier Settlements records payments and already-received cash refunds only, with a unique
  reference and audit history. A supplier credit is not itself a refund.

- Quotation approval always checks the reviewed quote version. The UI also pins the policy version
  from `GET /api/orders/{id}/approval-review`; legacy clients can omit the policy version but
  still follow current server rules. Owners and super admins can set the inclusive INR threshold for
  senior approval and prevent any recorded author/editor from approving. New approvals record the
  policy and reviewer that were used, without retroactively creating evidence for old approvals.
  Both optional rules are off on upgrade until a workspace owner or administrator enables them.
- Employees > Assignments maintains a single current assignment for each lead or pipeline record;
  a manager releases it before reassigning. The last release is retained until reassignment.
  An assigned lead cannot be hard-deleted, which preserves its linked record.
- Finance > Bank Reconciliation accepts only the documented incoming-credit CSV format. Keep raw
  statement rows, debits, fees and unreviewed unrelated entries outside the CRM. A matched credit
  is not a refund, bank instruction or adjustment to the payment ledger.

## Required before a production rollout

1. Decide organization/tenant isolation policy. This build does not support multiple isolated businesses
   in one deployment. Review employee and customer privacy, access grants, audit retention and tested
   backup/restore.
2. Run migration/restore rehearsal against a snapshot and explicitly validate existing balances.
   Use the [local synthetic migration and restore rehearsal](../ops/postgres-restore-smoke.sh) to
   exercise an empty PostgreSQL install or a populated upgrade. Real staging data needs separate
   authorization and validation. Moving H2 data to PostgreSQL is a distinct job.
3. Validate TLS, secrets/key rotation/revocation, shared and ingress login throttling, monitoring,
   health checks, load and secure export behavior. Limit database grants and keep the application offline
   until acceptance checks are signed off.
4. Meet accessibility targets with assistive technology; add CI browser and migration gates and require
   passing reviews/checks on main. Docker example is local; validate image pipeline and pinned digests
   before production. Review the resolved chart library's licensing before commercial deployment:
   [ApexCharts license terms](https://apexcharts.com/license/).
5. Treat stock valuation as current catalog unit cost × on-hand quantity, not FIFO or official accounting.
   Revenue excludes tax and recognizes credits on their posted date; net profit subtracts net recorded cost and booked operating expense. Recorded
   receipts and booked expenses are shown separately, not characterized as complete cash flow.
