# Production acceptance and operations

Passing local tests and CI is necessary but not sufficient for production. This release remains a
single-business deployment. Never point an unreviewed release at live credentials, customer data, or financial integrations.

## Configure a staging environment before production

1. Use a supported managed PostgreSQL instance on a private network. Require TLS verification from app to DB.
   Run Flyway with a dedicated account that can make schema changes, and use a separately restricted
   application account for runtime. Review grants on tables and sequences in that staging environment.
   Apply migrations forward only, never enable Flyway clean, baseline-on-migrate, or Hibernate update in PostgreSQL.
2. Store JWT, database, and bootstrap credentials in your deployment's secret manager. Set a random JWT secret
   with at least 32 bytes. To revoke bootstrap sessions when rotating its password, increment
   `CRM_BOOTSTRAP_VERSION` on all app replicas at once. JWT-key rotation invalidates access JWTs;
   to revoke refresh sessions as well, revoke the corresponding persisted sessions under the incident procedure.
3. Put the frontend and `/api` on the same HTTPS origin. PostgreSQL profile uses a Secure,
   HttpOnly, SameSite=Strict rotating refresh cookie, fixed seven-day session, and 30-minute max access tokens.
   Do not configure wildcard credentialed CORS on auth endpoints. The refresh/logout endpoints require a
   non-simple browser marker; business APIs require explicit bearer authentication. Tokens are not stored in
   JavaScript storage. Rotate the TLS and signing material on a rehearsed schedule.
4. Use trusted ingress rate limits for login/refresh and total request limits. Do not accept
   client-supplied forwarded IP headers unless overwritten by your ingress. The application's login limit
   is per instance, and by default proxies may share one apparent client address. Load-test realistic shared-IP
   behavior and set limits at your actual edge before release.
5. Configure probes against the backend on its private network. `GET /actuator/health/liveness` checks
   application liveness; `GET /actuator/health/readiness` also checks reachable persistence.
   The probe responses omit internals. Do not expose Actuator to the public frontend.
   Configure logs with secret redaction and alert on elevated error rates, database latency/pool exhaustion and
   prolonged readiness failures. Add metrics to your restricted monitoring environment, not to the public edge.
6. Use CI-tested, scanned/pinned artifact images; record SBOM and approved dependency licenses. Validate
   container start, stop, upgrade, browser tests, authorization segregation, and safe limits with realistic volume.

## Cash-only deployment scope

Configure `CRM_BILLING_SELLER_NAME` and, where appropriate, `CRM_BILLING_SELLER_ADDRESS` before issuing
customer-facing invoices. New standard PDFs snapshot this identity, the buyer name/address, and
named items at issue. Verify long names, the supported text, amounts, and page breaks using synthetic
bills. Updating a profile after issue does not rewrite a bill; verify document formatting before rollout.
Keep the optional notification, payment, and SSO labs disabled in staging and production. Validate
normal username/password sign-in and record only cash already received. For a synthetic issued bill,
verify that a partial receipt changes the outstanding amount, the final receipt settles the bill, and
the cash receipt downloads only to an authorized user. Confirm that no external message, bank call,
or SSO request is made. The receipt PDF is not an invoice or statutory tax document.

## Migration, restore and release acceptance

- Fetch a consistent DB snapshot. Restore to an isolated **staging** DB, then run the exact Flyway release.
  If moving H2 data to PostgreSQL, use a separately reviewed migration with stable legacy IDs, FK checks and
  reconciliation, not Hibernate schema update. Confirm scale, currency, zone, tax rates, and column defaults.
- Reconcile counts and sums before/after: warehouse on-hand ledger, tracked lot/serial balance, original sales,
  posted credits, cash receipts, remaining receivables, supplier returns and booked operating expenses.
  Sales credits are recognized on their own event date and never change cash receipts.
- Record recovery point/time targets and timings. Test a restore independently of the source DB
  and verify key user workflows. Restore approval and rollback owner must be named by the operator.
  Do not roll back a destructive or incompatible schema with improvised SQL.
- Exercise identity: all configured roles, revoked user, session rotation, refresh races, logout across tabs,
  denied cookie-only business mutation, backup operator and restricted report exports.
- Verify load, monitoring/alert routing, independent accessibility checks and legal/business requirements
  for invoices/credits, payroll, and financial reporting. Demo internal documents are not GST/IRN e-invoices.

## Synthetic PostgreSQL restore rehearsal

Use a disposable local PostgreSQL cluster containing **synthetic data only**. Do not use an SSH
tunnel, port forward, proxy to a shared database, or production/staging credentials or data. Use
matching PostgreSQL server/client major versions and install `psql`, `pg_dump`, and `pg_restore`.
This script is Linux-oriented and uses Bash and GNU `stat`.

The CI restore smoke uses PostgreSQL 16 server and client tools. It owns a disposable local
cluster, records a synthetic sale, invoice, and partial payment, runs the reconciliation below,
then starts the app on the restored database and verifies the invoice balances and catalog lookup.
To run it locally, put the matching PostgreSQL server and client tools on PATH and use
`./ops/postgres-restore-smoke.sh path/to/packaged-crm.jar`. Run as a non-root user.
To check a populated upgrade as well, pass the trusted previous release JAR as the second argument:

```sh
./ops/postgres-restore-smoke.sh path/to/candidate.jar path/to/previous-release.jar
```

This seeds the previous version first, then starts the candidate on that populated source and
checks the business records before dumping and restoring it. The previous release must support
the synthetic seed scenario used by the runner. This does not test downgrading the schema.

1. Create two separate scratch databases in the same local cluster, such as
   `crm_rehearsal_source` and `crm_rehearsal_target`. Give the rehearsal role read access to
   the source and ownership of the empty target. Let the app migrate only the source, then
   seed synthetic sales, a posted credit, a payment, stock across two warehouses, tracked stock,
   an expense and a supplier return. Stop the app and all writers to the source. Use the default,
   untouched `public` schema on the target; do not run Flyway against the target before restoring.
2. Put the disposable role's password in an operator-owned file, mode `0600`, with entries for
   `127.0.0.1` and both exact database names. Do not commit that file or paste it into shell history.
3. Validate the invocation and then execute the rehearsal (adjust the local port and role):

   ```bash
   ./ops/verify-postgres-restore.sh --dry-run 55443 crm_rehearsal_source crm_rehearsal_target crmtest
   CRM_REHEARSAL_PGPASS=/absolute/path/to/rehearsal.pgpass \
     ./ops/verify-postgres-restore.sh 55443 crm_rehearsal_source crm_rehearsal_target crmtest
   ```

   Dry run only checks arguments; it does not connect or prove target emptiness. Execution
   requires literal loopback and scratch names, verifies both database identities, checks target
   emptiness twice and restores in one transaction, with no drop/clean/create flags. Keep the
   target reserved for this operation; do not allow other writers or connections during the test.
   It compares counts, sales/credits/receipts/receivables, expenses, bank credits, supplier
   returns and settlements, per-location stock, tracked receipt and delivery allocations, and Flyway history. Any mismatch fails.
   A failed post-restore comparison leaves the scratch target available for investigation;
   select a fresh empty target for any retry. The temporary archive is mode-private and removed
   when the process exits normally or handles an interrupt.
4. Save the pass/fail result and elapsed time in your release record. Start the app against
   the restored scratch DB separately and confirm readiness, dashboard balances, invoice and
   payment history, and warehouse stock. Judge those timings against the agreed recovery targets.

This is a logical `public`-schema restore and a sample reconciliation, not a byte-for-byte
comparison or proof of application recovery. It deliberately omits ownership and grants,
globals/roles, external files, replica recovery and point-in-time restore. Your dedicated
staging acceptance must separately validate those items, least-privilege grants, TLS,
monitoring, the actual backup service, and recovery targets.

References: [Spring Boot health endpoints](https://docs.spring.io/spring-boot/3.5/reference/actuator/endpoints.html)
and [NGINX rate limiting](https://nginx.org/en/docs/http/ngx_http_limit_req_module.html).

## Browser smoke on an isolated workspace

The browser-smoke job uses the project’s Compose deployment and disposable H2 data on the CI runner.
It uses a randomized admin password, JWT key, and MFA encryption key, and records only synthetic
quotes and accounts. It checks a mobile-sized role view, independent quotation reviewers, analytics
navigation, multilingual invoice text in the downloaded PDF, and enrollment and sign-in with an
authenticator. It also checks the skip link, mobile
sidebar keyboard focus and Escape handling, and focus containment and restoration in the quote dialog.
After signing in with MFA it reloads the workspace to verify session, route, and theme persistence.
This is not a full accessibility audit, and does not test a physical camera, live providers,
a production database, or TLS setup.

For a local rehearsal, install Poppler's `pdftotext` and use a fresh, separately named Compose project. Do not reuse an existing
workspace volume, use a port forward, or point the script at real customer data. With Compose
serving its loopback origin and synthetic credentials in your test environment:

```bash
python -m pip install playwright==1.62.0
python -m playwright install --with-deps chromium
CRM_SMOKE_DISPOSABLE=1 CRM_SMOKE_ORIGIN=http://127.0.0.1:8080 python ops/browser-smoke.py
```

Provision the test stack with its own random `CRM_ADMIN_PASSWORD`, `CRM_JWT_SECRET`, and
`CRM_MFA_KEY`. The smoke test requires a fresh workspace and creates fixture records. Retire only
the disposable project and its synthetic volume after the rehearsal.
