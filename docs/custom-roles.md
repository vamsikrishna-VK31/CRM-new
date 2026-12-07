# Custom roles

In **Administration → Custom roles**, a super admin creates a reusable role with one built-in
template. It starts with no business access. The template is an upper bound: selecting **Read &
write** will never enable an action the template or existing write restrictions would forbid.
Only the deployment bootstrap admin and accounts with the built-in Super Admin role can administer
accounts, roles or audit logs. Custom roles cannot use Super Admin as a template.

After saving a custom role, select it in **Create an account** or **Workspace accounts**. A change
of account assignment invalidates that account's existing sessions. A change to the role's
permissions or enabled state applies to subsequent API calls, including calls using previously
issued session tokens. An open browser's menus update when its session refreshes; sign back in for
an immediate menu refresh. A disabled custom role can sign in to manage its own account security
but cannot access business workspaces. Disabling a custom role does not delete accounts or grants.

## Choosing permissions

- **Read only** covers approved list, detail and download actions, not edits. **Read & write**
  also covers permitted mutations in that area. New API actions are closed for custom roles
  until explicitly mapped and reviewed.
- Select **Reports** and the relevant data area to show and export each report. Cash receipts
  require **Payments**, and profitability requires **Profit and business analytics**.
- The dashboard, analytics, and in-app notifications are intentionally broad. Dashboard and
  analytics combine business-wide indicators. Notification readers can see cross-workspace
  summaries related to stock, balances, customers, leads, tasks and orders. Give these grants
  only to staff allowed to see that broader information. A module grant can also show linked
  summaries intrinsic to that module, such as who a task is for or whether a sale was paid.
- Lead conversion requires write access to **Leads** and **Customers**. Viewing a customer's
  purchase and payment timeline requires read access to **Customers**, **Sales**, and **Payments**.
  Catalog and customer lookups in editing flows require their respective read grants. Inventory
  includes warehouse/tracking API access; stock tracking screens additionally use product lookup.
- Global search, notification workflow settings, quotation policy settings, external integration
  labs, and administrative APIs are unavailable to all custom roles. Existing bank reconciliation
  data is a read-only grant; there is no external bank connection. The app does not send messages
  or move money. Audit records show account assignments and each custom-role permission change.

These controls limit workspaces and operations inside one business. They do not provide
per-record sharing, per-field masking, team-only scope, or tenant isolation.
