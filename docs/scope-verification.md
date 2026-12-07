# CRM-New scope and release checklist

This checklist distinguishes implemented features, intentionally excluded integrations, and
work that still needs validation or a decision. See [release status](release-status.md) for
more detail and confirmed limitations.

| Original feature area | What the cash-only build supports |
| --- | --- |
| Dashboard and analytics | Revenue, profit, receivables, inventory and business activity; dated comparisons and forecasts only where the records support them. |
| Leads, customers and tasks | Lead pipeline, assignment and conversion, follow-ups, customer history, activity, notes, tags, and saved contact views. |
| Products | SKU, barcodes, product image URL, category, brand, selling price, cost, tax, and versioned price history. Catalog search and category, brand, stock and active-state filters operate before pagination. |
| Stock and vendors | Warehouses, lot/serial tracking, counts, transfers, reorder alerts, quarantine custody, purchasing, partial receipts and returns. |
| Sales and invoices | Quotations, approval controls, delivery, posted sales/returns, ordinary invoice PDFs with supported multilingual text, searchable invoices, due/overdue filters. |
| Cash and collections | Manual cash-only customer payments, partial payments, repeat-safe receipts, receipt PDFs, cash receipts reports, aging and internal follow-ups. No processing or transfer of funds. |
| Expenses and profitability | Expenses and category budgets, revenue, product/customer/category profitability and recorded cash trends. The stock valuation is not FIFO or a statutory ledger. |
| Employees and reports | Staff and attendance records, lead/order assignments and reporting exports in PDF, Excel and CSV. |
| Notifications and permissions | Built-in rules plus a configurable in-app trigger/condition/action builder and run history. Local login, reusable custom roles with explicit read/write grants bounded by their templates, additional sensitive-action restrictions, audit records and optional authenticator. |

**Capability boundaries:** Workflows use supported internal events, conditions, and actions rather
than arbitrary code. Custom roles never grant access an underlying template can't exercise and
don't replace administrator privileges. Invoice PDFs cover bundled Latin, Telugu and Devanagari
scripts, not all scripts or all PDF reports. Production multi-business isolation and full parity
with the original frontend testing/state tooling are not implemented.

**Explicitly excluded:** Email/SMS delivery, live banking and online payment integrations,
organization SSO, and statutory GST e-invoicing. Ordinary invoices and cash receipts remain in scope.

**Before go-live:** Get approval for a staging target, enter the business seller details, check invoices
and receipts with representative sample names, validate access roles and supported phones, and
rehearse restore, rollback and reconciliation on the intended infrastructure. Verify TLS, load and
monitoring there. See the [production runbook](production-runbook.md).
