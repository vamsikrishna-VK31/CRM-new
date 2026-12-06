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
| Sales and invoices | Quotations, approval controls, delivery, posted sales/returns, ordinary invoice PDFs, searchable invoices, due/overdue filters. |
| Cash and collections | Manual cash-only customer payments, partial payments, repeat-safe receipts, receipt PDFs, cash receipts reports, aging and internal follow-ups. No processing or transfer of funds. |
| Expenses and profitability | Expenses and category budgets, revenue, product/customer/category profitability and recorded cash trends. The stock valuation is not FIFO or a statutory ledger. |
| Employees and reports | Staff and attendance records, lead/order assignments and reporting exports in PDF, Excel and CSV. |
| Notifications and permissions | Built-in configurable in-app rules for task due dates, lead follow-ups, new customers and new sales records. Local login, role-based access, restrict-only additional controls, audit records and optional authenticator. |

**Not implemented as originally described:** Free-form workflow builder, arbitrary custom roles
and grant rules, production multi-business isolation, and full parity with the original frontend
testing/state tooling. Native-script invoice PDF rendering has not been verified. These are not
made complete by passing CI.

**Explicitly excluded:** Email/SMS delivery, live banking and online payment integrations,
organization SSO, and statutory GST e-invoicing. Ordinary invoices and cash receipts remain in scope.

**Before go-live:** Get approval for a staging target, enter the business seller details, check invoices
and receipts with representative sample names, validate access roles and supported phones, and
rehearse restore, rollback and reconciliation on the intended infrastructure. Verify TLS, load and
monitoring there. See the [production runbook](production-runbook.md).
