# CRM-New repository audit

**Baseline:** private GitHub repository `vamsikrishna-VK31/CRM-new`, `main` at
[`99f4842`](https://github.com/vamsikrishna-VK31/CRM-new/commit/99f48428c233defb65b312957f9b4448d0823352).
This is the existing repository, not the separately supplied source ZIP. Scope: all 45 tracked files,
GitHub CI configuration, desktop/mobile navigation and runtime smoke results for this commit. The audit
does not certify production readiness or represent a penetration test.

## Existing Features

| Area | Working baseline | Incomplete or absent |
| --- | --- | --- |
| Platform | Angular 20 + Material buttons and Tailwind; Java 21 / Boot 3.5; H2 file storage, Spring Data JPA; startup admin, BCrypt and signed JWT; dependency install/build and backend CI | No durable user or permission store, reproducible npm lock, production database, Docker/Compose, versioned migrations or deployment |
| Dashboard | Real sales revenue, gross/net profit, period revenue, receivables and record counts; desktop/mobile shell, search of module names, compact sidebar and theme toggle | Inventory value unbound; charts all placeholders; gross profit not surfaced; no comparisons, debtors, product ranking, activity or actionable insights |
| Leads | Paged list, create/edit/delete, seven stages, notes, source, priority, assignee text, follow-up date | No Kanban, conversion, owner relationship, activity timeline, scheduled tasks, reminders or tags |
| Customers | Paged create/edit/delete; company, contact, GST, address, segment and rating fields | No purchase/payment timeline, activity history, customer value or declarative segmentation |
| Products | Paged list/detail, create/update, unique SKU and stored barcode, price, cost, tax, reorder threshold, active state, stock flags | Category and brand are free text; image URL stored but not rendered in catalog; no barcode scan, managed media or real catalog tax rules |
| Inventory | Transactional stock in/out and transfers; warehouse code, movement history, oversell guard and low/out status | No warehouse master, lot/serial traceability, reconcile/count workflow, historical/valuation reporting or forecasting |
| Sales | Direct one-product sale with tax, captured costs and stock deduction | No line-item orders, quotation, approval, fulfilment, cancellation, discount, return, invoicing, credit note or pipeline |
| Payments | Sale-linked manual cash/UPI/transfer/card entries and partial settlement; reject overpayment, receivables totals | No invoice/vendor allocation, gateway, cash reconciliation, collection aging or due reminders |
| Expenses | Record/list expenses with categories, date, amount; total, month and year summary | No edit/reversal, approval, evidence upload, budgets or report exports |
| CI | Baseline GitHub CI run [#26](https://github.com/vamsikrishna-VK31/CRM-new/actions/runs/47608630722) green; local Angular build and eight mocked backend tests passed | No frontend spec/runner configured, browser gate, real API/database tests, dependency review or enforcement from branch protection |

## Missing Features

- **Purchase management:** vendor master, multi-line purchase orders, receiving, returns and payable settlement.
- **Invoicing:** immutable financial documents, sequence/numbering, GST breakdown, PDF, due dates, credit notes, reversals and tax rules. A sale is not an invoice.
- **People and access:** employee/department master, attendance, assignments, durable roles/permissions, account lifecycle, recovery, optional organizational SSO and audit review.
- **CRM automation:** customer/lead timelines, tasks/follow-up/reminders, workflows, activity feed, Kanban, saved views, global search, filters and tags.
- **Intelligence and reporting:** persisted activity, explainable owner recommendations, cash-flow and margin views, dimensions, budget/forecasts with data sufficiency checks, reports and PDF/Excel/CSV export.
- **Notifications:** durable events/read state, user preferences, retry rules, collections/follow-up/stock notifications.
- **Stock depth:** controlled warehouse/reference data, secure barcode/media workflow, batch/serial integrity, quantity reconciliation, cost-layer policy and reorder/forecast support.

## Technical Debt

| Priority | Evidence | Problem and remediation |
| --- | --- | --- |
| P0 | `application.yml`, repository root | H2 + Hibernate schema auto-update is development-only. Add versioned schema/data migrations, a supported production DB, backup/restore and rollout/rollback validation. |
| P0 | `ContactService.java`, `Sale.java`, `Payment.java`, `StockMovement.java` | Raw IDs are not backed by foreign keys; hard-deleting a customer can leave historical sales orphaned. Use DB constraints and archival/restrict semantics. Scan existing data before enforcing constraints. |
| P1 | `CatalogService.java`, `StockMovementRepository.java` | Stock list runs a sum for each product. Batch projected balances; index movement keys and dates; load-test checkout and stock reconciliation under concurrency. |
| P1 | `DashboardController.java`, repository query methods | Several independent queries per request, duplicate receivables/pending collection values, no historical fact series and no valuation policy. Use bounded grouped projections; define quantities and monetary semantics. |
| P1 | `ContactController.java`, `SaleController.java`, `ExpenseController.java` | Public JPA entities and framework pagination JSON leak persistence details. Define explicit response/page contracts; preserve backward compatibility during migration. |
| P1 | `SaleService.java`, `CatalogService.java` | Posting relies on DB locking but only mock tests validate edge cases. Add integration coverage for rollback, parallel stock movements, conflict mapping and idempotency. |
| P1 | `frontend/src/main.ts`, `angular.json` | Root component owns navigation, auth, requests and contact views; pages eager, no router/guard/interceptor, NgRx registered without reducers, ApexCharts unused. Decompose by feature, implement Angular Router and reuse shared services and UI. |
| P2 | `.github/workflows/ci.yml`, `frontend/package.json` | Frontend dependencies float; CI silently falls back to npm install. Check in lockfile, use npm ci, build budgets, unit and browser tests. |
| P2 | `README.md`, `docs/roadmap.md` | Roadmap lists all modules as pending without distinguishing shipped groundwork. Use a capability matrix and a release checklist with evidence. |

## UI Problems

- Dashboard shows eight charts with the same placeholder, no owner tasks/insights, raw unformatted money,
  no growth periods and a nominal inventory tile with no value. Design the dashboard around decisions instead of placeholder panels.
- Navigation advertises seven unwired destinations: Business Intelligence, Purchases, Employees, Profit Analytics,
  Reports, Notifications and Administration. Button-driven screens cannot be bookmarked and do not support normal back/forward navigation.
- Product and warehouse fields require internal IDs or warehouse strings in stock and sales forms.
  Replace with searchable, validated business-name selectors while preserving stable IDs.
- Dialogs lack verified focus trapping, escape handling and restored focus. Hidden mobile navigation can remain
  keyboard-focusable; add correct expanded state, keyboard path and scroll containment.
- The theme and sidebar state reset after refresh; tables horizontally scroll but have no small-screen prioritization.
  Make preferences persistent, add content-first mobile layout and verify color contrast, keyboard, zoom and reduced motion.
- Plain enum names and mixed formatting weaken readability; use consistent INR and date formatting, status labels,
  loading/empty/error states and reusable feedback components.

## Security Problems

| Priority | Evidence | Defensive finding |
| --- | --- | --- |
| P0 | `SecurityConfig.java:18–22`, `AuthController.java:16–17` | Only one in-memory administrator; every token grants global administrator access. No per-feature least privilege, account lifecycle or isolated organization data. |
| P0 | Repository settings and CI | Main reported unprotected at audit snapshot. Require code review and verified security, test and build checks before merge; this audit does not change provider settings. |
| P1 | `SecurityConfig.java`, `AuthController.java` | Symmetric signed JWT and expiry exist; issuer/audience, operational rotation, refresh revocation and failed-login throttling are absent. Store keys in secrets management and validate lifecycle end-to-end. |
| P1 | `SecurityConfig.java`, browser login in `main.ts` | CSRF is disabled in a stateless bearer-only design; that is not by itself a CSRF vulnerability. If browser cookies hold a refresh session, protect cookie-authenticated state changes with CSRF tokens and secure cookie attributes. |
| P1 | Persistence/controllers | Actor fields on selected postings are not an audit trail; missing durable records for identity/role changes, exports, contact changes and stock adjustment, with restricted access and retention. |
| P1 | Input contracts, production ops | Validation annotations cover many lengths/amounts, but no uniform error contract, resource limits for exports, adversarial tests or dependency review. Render untrusted fields as text; allowlist media URL schemes; explicitly protect report exports from spreadsheet formula injection. |

## Recommended Improvements

1. **Stabilize the existing app.** Lock dependency resolution; add integration and browser tests for login, sales,
   partial payments, stock transfers, reload and mobile; establish database changes with preflight/rollback.
2. **Owner dashboard and design system.** Use blue `#2563EB`, slate `#0F172A`, green `#10B981`,
   amber `#F59E0B`, red `#EF4444`, and surface `#F8FAFC` via semantic tokens and contrast-safe
   text variants. Create responsive shell, saved theme, accessible drawers/dialogs, reusable tables,
   and real bounded dashboard reads. Mark missing dimensions as unavailable instead of inventing data.
3. **Transactional business workflow.** Finish staged sales, invoices and credits, purchasing/receiving,
   payment allocation and authorization first. Add warehouses/master data, movement adjustments,
   physical counts, batches/serials and valuation policy before projecting reorders.
4. **CRM workflows and records.** Add lead Kanban/conversion, customer timeline, follow-up/tasks, global search,
   filters/views, tags, notifications and employee/role administration with permission checks.
5. **Analytics and reliability.** Add reports with reconciled totals and access-controlled exports.
   Use observed data for predictive indicators; distinguish estimated analytics and true cash flow.
   Validate real DB migrations, audit persistence, failover/restore, concurrency, performance and accessibility.
6. **Release gate.** Production requires tenant/isolation decision, privacy and retention, role matrix,
   SSO/key management, auth and export abuse safeguards, responsible license review, GitHub checks,
   PostgreSQL migration rehearsal with a backup, capacity/load results, deployment/runbook, and a monitored rollback plan.

### Target project structure and database changes

- Angular: `core/auth` and typed HTTP contracts; `layout` shell and navigation; lazy feature folders for
  dashboard, contacts, catalog, inventory, sales, purchasing, invoices, payments, expenses, people, reports and admin;
  `shared/ui` tables, dialogs, chart wrappers, search/filter patterns and tokens.
- Spring Boot: retain package-by-domain and typed storage, split API DTOs from services and persistence,
  use a common error model, and add typed modules for identity, purchasing, invoicing and activity.
- Suggested deployable migration sequence: backup and report invalid references; create/baseline schemas explicitly;
  archive or resolve bad data with approval; add foreign keys/unique business constraints and supporting indexes;
  add purchasing and invoice tables; introduce auth/session plus append-only audit; keep H2 and PostgreSQL dialect
  tests separate. Never run Hibernate `update` on a production schema.
- Verification: Maven unit/API/transaction tests using real DB profiles, Angular/Jasmine/Karma or equivalent
  browser runner, desktop/mobile Playwright, accessibility keyboard/axe checks, and migration/concurrency rehearsals.

References: [Angular lazy loading](https://angular.dev/best-practices/performance/lazy-loaded-routes),
[Angular accessibility guidance](https://angular.dev/best-practices/a11y),
[Angular Material](https://material.angular.dev/), and [monday.com workspace patterns](https://monday.com/).
