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

References: [Spring Boot health endpoints](https://docs.spring.io/spring-boot/3.5/reference/actuator/endpoints.html)
and [NGINX rate limiting](https://nginx.org/en/docs/http/ngx_http_limit_req_module.html).
