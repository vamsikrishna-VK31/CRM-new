# CRM-New integration sandboxes

These are isolated development simulations, not enabled integrations. Keep the sandbox flags
off in deployed workspaces. Only administrators can use the sandbox tools under Administration.
No test sends an email or SMS, moves money, or touches a customer/vendor ledger.

| Sandbox | What it exercises | Not implemented here |
| --- | --- | --- |
| Email and SMS | Successful simulated delivery, one transient failure and explicit retry, recipient suppression, and idempotent request replay. No real recipient field or contact lookup. | Verified recipient enrollment, templates, provider delivery, scheduling, suppression policy for real recipients, and delivery callbacks. |
| Payments | Exact settlement, amount mismatch and duplicate event handling against fixed synthetic INR amounts. Results are in separate test storage. | Bank feeds, merchant checkout, signed provider callbacks, payout/refund execution, and reconciliation with live business records. |
| SSO | A signed token from a local synthetic issuer can be exchanged only for a prelinked synthetic CRM account; the local role and MFA policy remain authoritative. | Browser authorization-code flow, managed directory provisioning, organization/tenant accounts, discovery and production key rotation. |

To test email/SMS and payments in a disposable local Compose project, set
`CRM_NOTIFICATION_SANDBOX_ENABLED=true` and `CRM_PAYMENT_SANDBOX_ENABLED=true`, along with the
normal randomly generated test-only app credentials. Open **Administration**, check the desired
sandbox, choose a scenario and run it. These flags default to false, including in the downloadable
Compose example. The browser CI job deliberately enables them in its isolated synthetic stack.
Never run the smoke script against an existing CRM database.

SSO is a separate API-only test, disabled by default even when the other sandboxes are enabled.
Use only a locally generated RSA test key and an isolated workspace. Configure a literal loopback
issuer, a synthetic client ID, and only the test signer's Base64-encoded SPKI public key under
`crm.sso-sandbox.issuer`, `crm.sso-sandbox.client-id` and `crm.sso-sandbox.public-key`. Enable
`crm.sso-sandbox.enabled` only for that rehearsal. The application does not fetch issuer URLs.
The administrator links an existing active, non-owner/non-admin `sandbox.*` account to the
synthetic issuer and subject. The test exchanges a short-lived assertion using a same-browser
challenge and keeps local role and MFA checks. Use the test harness rather than any company
or live identity account.

## Decisions required for real integrations

- **SSO:** authorized sandbox tenant and issuer, local account linking, role provisioning and deprovisioning.
- **GST/IRN and statutory credit notes:** authorized test provider, legal entity, tax treatment and numbering
  reviewed by the business's tax owner. Existing PDF invoices and internal credits are not statutory filings.
- **Bank and payment processing:** authorized test provider, transaction scope, settlement/redelivery semantics
  and approval policy. No live accounts or money movement are part of this release.
- **Email/SMS:** approved provider and sender, verified recipient enrollments and approved suppression/retention.
- **Accounting:** approved valuation method, opening cost layers and balances, and sign-off on AP/tax rules.
- **Rollout:** authorized staging environment, real-world access and recovery checks, and an operator sign-off.

Do not send credentials or production data through chat or include them in fixtures.
