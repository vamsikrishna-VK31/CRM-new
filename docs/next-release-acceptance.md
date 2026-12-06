# CRM-New combined release acceptance

This checklist describes the combined implementation. It is not an assertion of staging or production sign-off.

## Internal workflows and evidence

- Quotation owners can opt into two different reviewers for quotes at or above the configured total.
  The first review does not advance the quote. The final approver is a business owner or super admin.
  Both reviews preserve the exact quote and policy revision; older single approvals are kept intact.
- Consolidated customer invoices support posted sales for one customer. Manual refund records and
  auditable bank corrections never send money. See [finance workflows](finance-workflows.md).
- Supplier invoice records capture stated tax/withholding evidence. Multi-PO payments apply to an
  explicit allocation per order; manual bank matching links an exact recorded debit. These aren't
  statutory supplier invoices, AP tax accounts, or live bank instructions.
- Tracked inventory requires explicit identity counts and exact sale allocations. Returned damaged or
  expired goods may stay in separate quarantine custody or be recorded as already disposed; custody
  does not increase sellable stock. Quarantine disposal does not release goods for sale. Expired lots
  cannot be manually added to sellable inventory or transferred; an authorized removal is possible.
  Camera scanning decodes on the device and still offers manual/barcode keyboard entry. Confirm
  camera permissions on real supported mobile hardware before enabling this for customers.
- Employee assignment releases retain their history. Dated outcome evidence starts when captured;
  it does not reconstruct historical assignment ownership or interpret missing attendance as absence.
- Analytics separates recorded cash from booked expenses, discloses the period and data coverage,
  and reports forecasts with an out-of-sample baseline when the record is sufficient. The health
  score requires observed inventory valuations and labelled factors; it is not an industry-calibrated
  rating. It does not replace a cash ledger, bank reconciliation, or statutory accounts.
- Account recovery uses a one-time administrator-issued code, valid for 15 minutes. The workspace
  administrator must verify identity and share the code through an approved private channel. The
  application does not email it; older sessions are invalidated on use. Password recovery never
  removes an already enrolled authenticator.
- Configure a dedicated secret manager value for CRM_MFA_KEY (base64 of exactly 32 random bytes)
  to enable enrollment for stored accounts. Share the same key with each app replica, keep it
  separate from the JWT key and DB backups, and verify restore of the key. Do not rotate it
  independently of encrypted authenticators; there is no automatic re-encryption workflow.
  Lost authenticator recovery needs a separate identity-verification procedure. The deployment-
  managed bootstrap admin is a break-glass account, not eligible for enrollment or in-app recovery;
  restrict and audit it at the deployment boundary.
- Administrative write restrictions can reduce permitted high-impact actions for existing roles
  and do not grant access. Sensitive endpoints enforce the current policy immediately; visibility
  hints in open tabs refresh with the session. Account activity logs contain events, not credentials.

## Still blocked or outside this scope

| Capability | Required before sign-off |
| --- | --- |
| Indian statutory GST invoices / IRN and tax credit notes | Legal entity and approved tax/numbering rules, authorized IRP or service provider sandbox, and statutory reconciliation/approval. Internal invoice PDFs do not satisfy this. |
| Automatic bank feeds and gateway actions | Selected providers, written direction on allowed account scopes and approval controls, authorized test credentials, reproducible sandbox transactions and reconciliation. Manual ledger recording is not execution. |
| External email/SMS notifications and retries | Approved provider, verified recipient enrollment, suppression and retention policy, authorized sandbox and delivery/failure tests. Only in-app notification is enabled. |
| Organization login / SSO | Selected identity provider, issuer/client registration and redirect configuration, account linking and deprovisioning rules, tenant-isolation decision, and staged identity tests. |
| Cost-layer valuation, supplier AP tax balances, and full cash-flow ledger | Approved accounting basis and opening balances, handling of layer corrections and refunds, bookkeeping treatment for withholding/tax and settlement reversals, and accountant reconciliation. |
| Historical/forecast acceptance | Additional retained history and validation against actual demand/results by the business. |
| Production rollout | Review architecture consolidation, real authorized staging migration and rollback, least-privilege data access, TLS/secrets/edge limits, load, assistive technology, supported mobile camera, backup recovery and monitoring. See [production runbook](production-runbook.md). |

Never copy real credentials or customer data into development fixtures. A locally passing feature or
a passing CI run is not evidence of live integration or commercial readiness.
