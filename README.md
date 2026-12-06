# Shubhstra WhatsApp Clinic Platform

Shubhstra combines a WhatsApp automation backend, a doctor-facing dashboard, and a
Spring Boot reminder worker. The Node.js backend handles webhooks and clinic workflows;
the dashboard supports staff operations; the Java worker delivers reminders from the
Postgres outbox with leases, retries, and dead-lettering.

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

## Local development

Requirements: Node.js 20+, npm, Java 17, Maven, and Docker (for the local reminder
Postgres instance). Run commands from the repository root unless noted.

1. Copy the relevant examples to local environment files:
   - Root backend: `.env.example` to `.env`
   - Dashboard: `shubhstra-dashboard/.env.example` to `shubhstra-dashboard/.env.local`
   - Reminder worker: `shubhstra-reminder-service/.env.example` to
     `shubhstra-reminder-service/.env`
2. Replace placeholders with your own development credentials. Use the Supabase schema
   in `shubhstra-reminder-service/db/schema.sql` for a fresh Supabase project.
3. Install and start the backend:
   ```sh
   npm ci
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
   mvn spring-boot:run
   ```
   The compose file initializes the local outbox tables and enqueue RPC. It does not
   provision Supabase Auth, clinic tables, or real WhatsApp credentials. Spring Boot
   reads process environment variables; it does not automatically load `.env`. For
   PowerShell, set the worker values in that terminal before `mvn spring-boot:run`:
   ```powershell
   $env:DB_URL = "jdbc:postgresql://localhost:5432/shubhstra_reminders"
   $env:DB_USER = "shubhstra"
   $env:DB_PASSWORD = "replace-with-local-postgres-password"
   $env:SUPABASE_URL = "https://your-project.supabase.co"
   $env:SUPABASE_JWKS_URL = "https://your-project.supabase.co/auth/v1/.well-known/jwks.json"
   $env:WHATSAPP_TOKEN = "replace-with-whatsapp-access-token"
   $env:PHONE_NUMBER_ID = "replace-with-whatsapp-phone-number-id"
   mvn spring-boot:run
   ```
6. Backend tests: `npm test`. Worker tests: from its folder, `mvn -B verify`.
   Dashboard production build: from its folder, `npm run build`.

The backend listens on port 3000 by default, the dashboard on port 3001, and the worker
on port 8080. Dashboard requests use `NEXT_PUBLIC_API_URL` and
`NEXT_PUBLIC_REMINDER_API_URL`; configure Node CORS and the reminder service's
`ALLOWED_ORIGINS` for the dashboard origin when deploying them on different hosts.

## Environment variables

All example files contain placeholders only. Do not copy secret values into source
control, CI configuration, dashboard `NEXT_PUBLIC_*` variables, or issue reports.

| Application | Variable | Purpose |
| --- | --- | --- |
| Backend | `PORT`, `NODE_ENV` | HTTP port and runtime mode |
| Backend | `WEBHOOK_VERIFY_TOKEN` | Meta webhook verification |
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
| Reminder service | `WORKER_BATCH_SIZE`, `WORKER_LEASE_SECONDS`, `WORKER_POLL_DELAY_MS` | Worker claim batch and polling configuration |
| Reminder service | `RETRY_BASE_SECONDS`, `RETRY_CAP_SECONDS` | Exponential retry delay bounds |

## Security decisions

- The dashboard uses only the Supabase anon key in browser code; Supabase Row Level
  Security (RLS) scopes tenant data. The service-role key is server-only.
- Node API routes verify Supabase bearer tokens and resolve the doctor from the verified
  user identity rather than trusting a client-supplied doctor ID.
- Dashboard doctor provisioning and the backend recall trigger require a valid Supabase
  bearer token for an email listed in `ADMIN_EMAILS`. Configure that list in both the
  dashboard hosting environment and backend environment as applicable.
- The dashboard doctor-provisioning endpoint has a per-IP in-memory rate limit. On
  multi-instance deployments it is instance-local; trust `x-forwarded-for` only when
  set by the hosting proxy, since clients must not be allowed to choose their own IP.
- The Meta webhook verification GET is intentionally public. Incoming webhook POST
  requests require `META_APP_SECRET` signature verification. The Android missed-call
  endpoint requires a doctor's Supabase bearer token and only sends to a patient already
  associated with that doctor.
- The reminder service prefers Supabase JWKS verification restricted to ES256/RS256;
  HS256 is a fallback configuration. API endpoints require a valid JWT, doctors resolve
  from the verified `sub`, and email fallback is disabled by default.
- The outbox enqueue and cancellation RPCs are restricted to `service_role`. Reminder
  payloads use placeholders and avoid patient phone/name data.
- Worker leases and `FOR UPDATE SKIP LOCKED` allow multiple workers to claim disjoint
  batches. Delivery is at-least-once: a process crash after WhatsApp accepts a message
  but before the database marks it sent can cause a repeat.

## Known limitations and next steps

- The worker needs an actual Supabase project/schema and valid WhatsApp/JWT settings to
  exercise end-to-end; local Docker Postgres alone does not reproduce Supabase Auth,
  RLS, or doctor tables.
- Delivery is at-least-once, not exactly-once. A WhatsApp send followed by a database
  failure has a small duplicate-delivery window.
- A failed cancellation after an appointment status/time update can leave old reminder
  events until the cancellation is retried or the worker's appointment eligibility
  guard skips them. Reschedule is implemented in the Node API but not yet exposed as a
  dashboard workflow.
- CI validates backend JavaScript syntax and tests, builds the dashboard, and runs the
  reminder-service Maven verification. It uses placeholders and does not perform live
  deployment or external-service integration tests.
- Before enabling Java reminders in production, run the Supabase schema, verify the
  worker can connect using a Supabase direct/session-mode connection (not transaction
  pooling for `SKIP LOCKED`), set server-only credentials in the hosting platform, and
  test enqueue, cancel, retry, and dead-letter paths with a non-production clinic.
