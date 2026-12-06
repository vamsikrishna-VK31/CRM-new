# Internal finance workflows and external integration gates

These workflows are ledger records, not payment initiation or statutory documents. A verified
provider sandbox and business sign-off are required before advertising any external capability.

## Consolidated invoices

In **Invoices → Issue invoice**, choose **Consolidate multiple sales from the same customer**
and enter 2–30 distinct posted sale IDs. The server locks them in ascending order, rejects mixed
customers and previously invoiced sales, and snapshots each posted sale's subtotal, tax and total.
An invoice does not alter the sales or their payment histories. Record payments against the original
sale, not the invoice header. Invoice and collections balances add the line-level paid and credited
amounts; the PDF shows each posted sale. This is not an e-invoice or tax credit note.

The original single-sale issue endpoint is unchanged. The consolidated API is
`POST /api/invoices/consolidated` with `saleIds` and optional `dueDate`. Legacy invoice fields
`saleId` and `saleReference` identify the first line; new clients must use `lines`.
V28 backfills one line for every earlier invoice without renumbering invoices or reposting money.

## Recording completed customer refunds

From **Invoices → Customer refund records**, look up the original payment ID. Finance users can
review and record a refund completed outside CRM, requiring the external transfer/cash reference,
amount, actual business date (IST), and reason. An exact retry of a reference is safe; changed data
under the same reference is rejected. Refunds are capped per payment and serialize against the sale.
The original receipt remains immutable. Net paid is reduced, which can reopen an outstanding
balance; refunds do not reduce recognized revenue, return inventory, or issue a credit note.
If the customer no longer owes the amount because goods were legitimately returned, book the
separate authorized internal sales credit after recording the refund, subject to the sales return
rules. Retain evidence of the actual refund externally. No gateway request is made.

## Correcting bank matches

In **Bank Reconciliation**, use **Unlink payment** on the incorrectly matched credit, review the
payment and amount, and give a reason. The current reviewed version and payment ID prevent stale
edits. **History** shows the immutable link/unlink decisions. Relinking requires the refreshed
version; the imported bank row and original payment are never deleted or edited. This is a
correction to a link, not a bank transaction or a reversal of a recorded payment.

## Provider-dependent work not verified or shipped

- **Statutory invoicing and credit notes:** Establish the legal entity and tax registrations,
  approved invoice/credit numbering, validated tax fields and business rules, and a Government
  Invoice Registration Portal or authorized integration provider with a sandbox. Require approved
  statutory invoice and credit scenarios, reconciliation, and tax review before claiming
  compliance, generating a real registration reference, or submitting documents.
- **Bank feeds:** Select the bank and authorized account-data provider and agree on account/consent
  scope. Require a sandbox, signed event verification or approved read-only polling, independent
  reconciliation, replay and statement-opening balance tests, retention and revocation checks.
  Manual credit CSV import remains the supported input.
- **Payment gateways:** Select a payment provider and merchant sandbox, agree on currency,
  cancellation, settlement and refund approval rules, and prove signature verification,
  destination controls, replay handling, reconciliation and operator sign-off. No payment
  credentials, real transfers, or provider webhook claims are part of this release.
