# CRM-New

Angular and Spring Boot CRM for a single business workspace. See the
[repository audit](docs/repository-audit.md) for the verified baseline and the
[release status](docs/release-status.md) for implemented workflows and remaining production gates.

## Local development

Use Java 21, Maven 3.9+, and Node 22.18+ (or Node 24). Set these secrets before starting:

- `CRM_ADMIN_PASSWORD`: at least 12 characters and at most 72 UTF-8 bytes.
- `CRM_JWT_SECRET`: at least 32 bytes. Generate a strong random secret and store it outside Git.

Start the backend (`mvn spring-boot:run` in `backend`) and the frontend
(`npm ci && npm start` in `frontend`). Open **http://localhost:4200**, then sign in as `admin`.
H2 uses `backend/data` by default when Maven is launched from `backend`. Use sample data only for development.

For a local container build, copy `.env.example` to `.env`, fill in the secrets and run
`docker compose up --build`. Open **http://localhost:8080**. The example binds only to loopback.
The named volume persists H2 data between restarts.

## PostgreSQL profile

Set `SPRING_PROFILES_ACTIVE=postgres`, `CRM_DB_URL`, `CRM_DB_USERNAME`,
`CRM_DB_PASSWORD` and the same application secrets. Start against a
**new empty database/schema**: Flyway applies the included versioned migrations and
Hibernate validates the schema instead of updating it. Optional `CRM_DB_MIGRATION_USERNAME`
and `CRM_DB_MIGRATION_PASSWORD` support separate DDL credentials. A restricted application account
must have grants for the tables and identity sequences. These migrations do **not** import an existing H2
database. Take a snapshot and reconcile transfers, balances and sales references before any data move.

When upgrading to the rotating-session build, existing legacy JWTs must be renewed by signing in again.
Account access changes and logout invalidate affected tokens. The PostgreSQL profile requires HTTPS
for its Secure refresh cookie. See the [production runbook](docs/production-runbook.md). The bootstrap admin password is set
from environment; additional role-scoped accounts are managed in Administration.

## Verify locally

- Backend: `cd backend && mvn verify`.
- Frontend: `cd frontend && npm ci && npm test && npm run build`.
- The browser uses the same-origin `/api/` proxy for both local development and the container sample.

Never expose the loopback demo as production. Configure a trusted TLS ingress with shared rate limiting,
database backups, metrics and alerting, separate secrets, reviewed operational controls, and the release
gates in [release status](docs/release-status.md).

## Customer ordering

1. Sign in as a super admin. In Administration, open Choose products for the shop.
   Search by name and publish each item you want to offer. The shop starts empty.
2. Share the same site's `/shop/index.html` over HTTPS. Customers can open it on
   desktop or use Add to Home Screen on supported phones. Ordering requires a connection.
3. Customers select quantities, enter their name and phone number, and place an order.
   The store shows INR prices with tax rounded per unit. An order reference confirms receipt.
4. Refresh Online orders in Administration. Use the phone link to confirm availability
   and arrange payment. Mark the order reviewed or reopen it as needed.

Requests do not reserve stock, create invoices or collect payment. Check inventory before
fulfilment. Before opening the shop to the public, configure ingress request limits,
abuse monitoring and a privacy notice and retention process for customer names and phone numbers.
