# In-app workflow reminders

The Notifications workspace keeps its existing stock, overdue task and overdue invoice checks. A separate
server-side scan records one occurrence per alert type, source record and business date in the single
configured organization (`default`). It uses Asia/Kolkata dates, not each browser's time zone. It does not
send emails, SMS, webhooks or calendar invites, and does not execute user-supplied actions.

- Due tasks appear on the due date while still open. After that, the existing overdue task alert applies.
- Lead follow-ups appear when due while the lead is open and still has the same follow-up date.
- New customers use a real creation timestamp; existing customers without one stay undated and never
  produce a fabricated "new customer" alert. Sales pipeline alerts use the original order record's
  creation timestamp; a record may still be a quotation.
- Each scan considers seven prior dates for catch-up, processes at most fifty new records per category,
  and never recreates an already-seen occurrence. Historical processing evidence survives read actions and
  source resolution. Inbox history is limited to the latest fourteen prior dates and the configured
  per-category preview limit. A task completed before a scan does not need a reminder.
- Existing role restrictions apply. Read markers belong to the authenticated account; generated rows
  retain the system actor and any available source actor but do not expose those details in the inbox.

The job initializes after sixty seconds and scans every five minutes after the prior run finishes.
Deployment operators can set `crm.workflow.enabled=false` or adjust `crm.workflow.initial-delay-ms`
and `crm.workflow.delay-ms`. This setting does not turn off existing live alerts. Schedule and retention
are deployment policy, not user-configurable automation. Use a monitored worker/data-retention policy if
moving beyond one organization.
