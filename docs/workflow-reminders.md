# In-app workflow reminders

The Notifications workspace keeps its existing stock, overdue task and overdue invoice checks. A separate
server-side scan records one occurrence per alert type, source record and business date in the single
configured organization (`default`). It uses Asia/Kolkata dates, not each browser's time zone. It does not
send emails, SMS, webhooks or calendar invites, and does not execute user-supplied actions.

- By default, due tasks appear on the due date while still open. After that, the existing overdue task alert applies.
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
and `crm.workflow.delay-ms`. This setting does not turn off existing live alerts. Scan frequency and retention
remain deployment policy. Owners and super admins can configure the four built-in rules in
**Notifications → Built-in workflow rules**. Task and lead reminders can appear 0–14 days before
the due date; new-record rules can be enabled or disabled. Settings are versioned; the latest
editor and timestamp are recorded. Disabling or narrowing a rule hides affected reminders while
keeping existing events and read markers. Re-enabling a rule processes sources in its normal
catch-up window; it does not replay external actions. Use a monitored worker/data-retention policy if
moving beyond one organization.

## Custom workflow builder

Owners and super admins can open **Notifications → Workflow builder**. Each rule has a name,
one trigger, one optional condition, one in-app action, and a paused/enabled state. New rules
start paused in the UI. The action posts either an info notification or an attention flag;
it cannot modify a business record, send a message, or make a network request.

| Trigger | Optional condition |
| --- | --- |
| Open task is due | Linked to a contact |
| Open lead follow-up is due | Equal to one open lead stage |
| Customer is added | Rating is at least 1–5 |
| Sales pipeline record is started | Order total is at least the specified INR amount |

Dated rules use the Asia/Kolkata business date, 0–14 days' advance notice, and at most seven
days' catch-up. They never run for a due date before the current rule revision's effective day.
Creation-based rules consider records created after the revision took effect and no more than
seven days old. In all cases conditions are evaluated against current record details at scan
time. Each rule processes up to 25 matching records per scan; the workspace can store 50 rules.
Pause or repurpose a rule instead of deleting its historical evidence.

Editing uses the latest rule revision. Every actual edit stores settings, editor and timestamp.
Run history shows exactly which revision produced which in-app action, including after edits or
pauses. Repeated or overlapping scans don't duplicate the same rule, trigger, record and occurrence
date. Inbox preview shows the latest 20 custom alerts recorded in the last 14 days; per-account read
markers do not erase shared run history. Run history is paged separately. Keep the same data
retention and backup policy as audit records.
