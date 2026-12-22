# Shubhstra WhatsApp Clinic Platform

Shubhstra combines a WhatsApp automation backend, a doctor-facing dashboard, and a
Spring Boot reminder worker. The Node.js backend handles webhooks and clinic workflows;
the dashboard supports staff operations; the Java worker delivers reminders from the
Postgres outbox with leases, retries, and dead-lettering.

<img width="300" height="533" alt="demo" src="https://github.com/user-attachments/assets/f0faa3d6-2779-42c0-b107-11a4df05490f" />


## Architecture

```mermaid
flowchart LR
    Patient[Patient on WhatsApp] --> Meta[WhatsApp Cloud API]
    Meta --> Node[Node.js Express backend]
    Node --> Supabase[(Supabase Auth and Postgres)]
    Dashboard[Next.js dashboard] -->|Supabase anon key and RLS| Supabase
    Dashboard -->|JWT-authenticated API requests| Node
    Dashboard -->|JWT-authenticated reminder APIs| Worker
    Node -->|service-role RPC: enqueue/cancel| Outbox[(Reminder outbox)]
    Outbox --> Worker[Spring Boot reminder worker]
    Worker -->|JWT verification and doctor-scoped APIs| Supabase
    Worker -->|WhatsApp templates| Meta
```

The Node server, dashboard, and reminder worker are separate deployable applications.
Reminder enqueueing is controlled by `USE_JAVA_REMINDERS`; keep it `false` until the
worker, database schema, WhatsApp credentials, and Supabase JWT settings are ready.
See [docs/deploy.md](docs/deploy.md) for container, Render, and Vercel deployment steps.

## Local development

Requirements: Node.js 20.19+, npm, Java 17, Maven, and Docker (for the local reminder
Postgres instance). Run commands from the repository root unless noted.

1. Copy the relevant examples to local environment files:
   - Root backend: `.env.example` to `.env`
   - Dashboard: `shubhstra-dashboard/.env.example` to `shubhstra-dashboard/.env.local`
   - Reminder worker: `shubhstra-reminder-service/.env.example` to
     `shubhstra-reminder-service/.env`
   See [docs/local-e2e.md](docs/local-e2e.md) for a Supabase-backed end-to-end reminder
   walkthrough and safe LOG-mode delivery.
2. Replace placeholders with your own development credentials. Use
   `shubhstra-reminder-service/db/schema.sql` for a fresh Supabase project.
   **Do not run `shubhstra-reminder-service/db/000_local_supabase_roles.sql` on Supabase.**
   It is mounted only by the local Docker Compose setup to create compatibility roles in
   local PostgreSQL; Supabase manages those roles itself.
3. Install and start the backend:
   ```sh
   npm ci
   npm run check:secrets
   npm run lint
   npm test
   npm run dev
   ```
4. In a separate terminal, start the dashboard:
   ```sh
   cd shubhstra-dashboard
   npm ci
   npm run dev -- --port 3001
   ```
5. To run the worker locally, start its Postgres container and then the Spring app:
   ```sh
   cd shubhstra-reminder-service
   docker compose up -d postgres
   ```
   Set `DB_PASSWORD` to the same value as `POSTGRES_PASSWORD` in the worker's `.env`.
   The compose file initializes local compatibility roles, the outbox tables, and enqueue
   RPC. It does not provision Supabase Auth, clinic tables, or real WhatsApp credentials.
   Spring Boot reads process environment variables; it does not automatically load `.env`.
   In PowerShell, set the worker values before starting the service:
   ```powershell
   Set-Location shubhstra-reminder-service
   $env:DB_URL = "jdbc:postgresql://localhost:5432/shubhstra_reminders"
   $env:DB_USER = "shubhstra"
   $env:DB_PASSWORD = "replace-with-local-postgres-password"
   $env:SUPABASE_URL = "https://your-project.supabase.co"
   $env:SUPABASE_JWKS_URL = "https://your-project.supabase.co/auth/v1/.well-known/jwks.json"
   $env:ALLOWED_ORIGINS = "http://localhost:3001"
   $env:WHATSAPP_TOKEN = "replace-with-whatsapp-access-token"
   $env:PHONE_NUMBER_ID = "replace-with-whatsapp-phone-number-id"
   mvn spring-boot:run
   ```
   Alternatively, after copying both backend and worker environment examples to `.env`
   files and configuring real Supabase credentials for the Node backend, start the
   containerized local stack from the repository root with `docker compose up --build`.
   The included PostgreSQL instance is for local schema/worker development; it does not
   replace the Supabase Auth and REST APIs used by the Node backend.
6. Backend tests: `npm test`. Worker tests: from its folder, `mvn -B verify`.
   Dashboard production build: from its folder, `npm run build`.

The backend listens on port 3000 by default, the dashboard on port 3001, and the worker
on port 8080. Dashboard requests use `NEXT_PUBLIC_API_URL` and
`NEXT_PUBLIC_REMINDER_API_URL`; configure Node CORS and the reminder service's
`ALLOWED_ORIGINS` for the dashboard origin when deploying them on different hosts.

## Environment variables

Example files use placeholder credentials and local defaults. Replace credentials with
your own development values; never commit real secrets or put them in CI configuration,
dashboard `NEXT_PUBLIC_*` variables, or issue reports.

| Application | Variable | Purpose |
| --- | --- | --- |
| Backend | `PORT`, `NODE_ENV` | HTTP port and runtime mode |
| Backend | `WEBHOOK_VERIFY_TOKEN` | Required at startup; validates Meta webhook verification GET requests |
| Backend | `META_APP_SECRET` | Verifies the signature on incoming Meta webhook POST requests |
| Backend | `ADMIN_EMAILS` | Comma-separated, case-insensitive allowlist for backend admin operations |
| Backend | `SUPABASE_URL` | Supabase project URL |
| Backend | `SUPABASE_SERVICE_ROLE_KEY` | Server-only privileged database and RPC access |
| Backend | `WHATSAPP_TOKEN`, `PHONE_NUMBER_ID` | WhatsApp Cloud API credentials |
| Backend | `GEMINI_API_KEY` | Optional AI integration |
| Backend | `USE_JAVA_REMINDERS` | Route reminder events through the Java outbox worker |
| Dashboard | `NEXT_PUBLIC_SUPABASE_URL` | Supabase project URL |
| Dashboard | `NEXT_PUBLIC_SUPABASE_ANON_KEY` | Public Supabase key; access is constrained by RLS |
| Dashboard | `NEXT_PUBLIC_API_URL` | Node backend URL used by dashboard API calls |
| Dashboard | `NEXT_PUBLIC_REMINDER_API_URL` | Spring reminder service URL used by the reminders page |
| Dashboard server | `SUPABASE_SERVICE_ROLE_KEY` | Server-only dashboard admin route; never expose to browser code |
| Dashboard server | `ADMIN_EMAILS` | Comma-separated, case-insensitive allowlist for doctor account creation |
| Reminder service | `PORT`, `DB_URL`, `DB_USER`, `DB_PASSWORD` | HTTP port and Postgres connection |
| Reminder service local Compose | `POSTGRES_DB`, `POSTGRES_USER`, `POSTGRES_PASSWORD`, `POSTGRES_PORT` | Local Postgres container; use the same credentials for `DB_*` |
| Reminder service | `SUPABASE_URL` | Supabase URL used for JWT issuer validation |
| Reminder service | `SUPABASE_JWKS_URL` | Preferred JWKS endpoint for ES256/RS256 JWT verification |
| Reminder service | `SUPABASE_JWT_SECRET` | HS256 fallback when JWKS is not configured |
| Reminder service | `ALLOWED_ORIGINS` | Allowed CORS origins, comma-separated |
| Reminder service | `WHATSAPP_TOKEN`, `PHONE_NUMBER_ID` | Fallback WhatsApp credentials when doctor-specific credentials are absent |
| Reminder service | `WHATSAPP_API_VERSION`, `WHATSAPP_CONNECT_TIMEOUT`, `WHATSAPP_READ_TIMEOUT` | WhatsApp endpoint and HTTP timeouts |
| Reminder service | `NOTIFICATION_MODE` | `WHATSAPP`, `LOG`, or unset for automatic selection (LOG when no doctor or master credentials are present) |
| Reminder service local only | `SPRING_PROFILES_ACTIVE=local`, `NOTIFICATION_FAKE_FAILURE` (`OFF`, `RETRYABLE`, or `PERMANENT`) | Enables controlled retryable/permanent failure demos; rejected outside the `local` profile |
| Reminder service | `WORKER_BATCH_SIZE`, `WORKER_LEASE_SECONDS`, `WORKER_POLL_DELAY_MS`, `WORKER_ID` | Worker claim batch, lease, polling, and instance identity |
| Reminder service | `RETRY_BASE_SECONDS`, `RETRY_CAP_SECONDS` | Exponential retry delay bounds |
| Reminder service | `DOCTOR_CACHE_TTL`, `ALLOW_EMAIL_FALLBACK` | Doctor lookup cache lifetime and opt-in legacy email identity fallback |

## Security decisions

- The dashboard uses only the Supabase anon key in browser code; Supabase Row Level
  Security (RLS) policies scope tenant data to `auth.uid()` and `doctors.auth_user_id`.
  The service-role key is server-only and bypasses RLS, so server APIs enforce ownership
  explicitly.
- Node doctor APIs verify Supabase bearer tokens and derive doctor identity from the
  verified user. Patient and appointment reads/updates are scoped to that doctor.
- Dashboard doctor provisioning and the Node recall trigger verify a Supabase bearer
  token and allow only emails in `ADMIN_EMAILS`. Provisioning also validates inputs,
  links `doctors.auth_user_id`, and applies an in-memory per-IP limit.
- The dashboard doctor-provisioning endpoint has a per-IP in-memory rate limit. On
  multi-instance deployments it is instance-local; trust `x-forwarded-for` only when
  set by the hosting proxy, since clients must not be allowed to choose their own IP.
- The Meta webhook verification GET is intentionally public. Incoming webhook POST
  requests require `META_APP_SECRET` signature verification. The Android missed-call
  endpoint requires a doctor's Supabase bearer token and only sends to a patient already
  associated with that doctor.
- The reminder service prefers Supabase JWKS verification restricted to ES256/RS256;
  HS256 is a legacy fallback only when JWKS is unset. Worker API endpoints require a
  valid JWT and resolve doctors from the verified `sub`; email fallback is disabled by
  default.
- The outbox has a unique idempotency key. Worker leases and `FOR UPDATE SKIP LOCKED`
  let concurrent workers claim disjoint events; exhausted or permanent failures move
  to the dead-letter table. Enqueue/cancel RPCs are restricted to `service_role`.
- Node and the Java worker share the same Supabase/PostgreSQL doctor, patient, appointment,
  and reminder-outbox database. Reminder payloads use placeholders rather than patient
  names or phone numbers.

## Known limitations

- Delivery is at-least-once, not exactly-once. If WhatsApp accepts a message but writing
  the `SENT` state fails, an expired lease can allow a retry and duplicate delivery.
- Doctor-specific WhatsApp access tokens are currently stored as plaintext in the
  `doctors` table. Database access controls apply, but application-level encryption at
  rest is not implemented and is needed before production use.
- Rescheduling is available through the authenticated Node API, but the dashboard has
  no reschedule UI.
- Node and Java intentionally share one database; schema changes and deployments must
  remain compatible across both services.
- The worker needs an actual Supabase project/schema and valid WhatsApp/JWT settings to
  exercise end-to-end; local Docker Postgres alone does not reproduce Supabase Auth,
  RLS, or doctor tables.
- The initial audit (2026-12-06) found 9 root runtime advisories and, in the dashboard,
  6 runtime plus 5 dev-only advisories. After safe, non-forced `npm audit fix` updates,
  the root has none (runtime: 0, dev-only: 0); the dashboard has two runtime and no
  dev-only advisories. The remaining findings are `next` (moderate) and its nested
  `postcss` 8.4.31 dependency (high; CSS output XSS and attacker-controlled source-map
  file disclosure/path traversal; GHSA-qx2v-qp2m-jg93, GHSA-6g55-p6wh-862q,
  GHSA-fxqj-rqcc-2cmp, GHSA-r28c-9q8g-f849). npm offers a fix by upgrading Next to
  16.5.0, a major-version change; it was not applied to avoid an unvalidated breaking
  upgrade.
- CI runs the tracked-file secret scan, backend ESLint and tests, dashboard production
  build, and reminder-service Maven verification. The dashboard build uses placeholder
  Supabase settings; CI does not perform live deployment or external-service integration
  tests.
- Before enabling Java reminders in production, run the Supabase schema, verify the
  worker can connect using a Supabase direct/session-mode connection (not transaction
  pooling for `SKIP LOCKED`), set server-only credentials in the hosting platform, and
  test enqueue, cancel, retry, and dead-letter paths with a non-production clinic.
