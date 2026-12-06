# Deployment guide

Deployment configuration contains variable names only. Put credentials in local ignored
`.env` files or the hosting provider's secret settings; never commit them. In
`render.yaml`, secret and deployment-specific values use `sync: false`, so Render prompts
for them instead of storing values in this repository.

## Local containers

From the repository root, copy `.env.example` to `.env` and
`shubhstra-reminder-service/.env.example` to `shubhstra-reminder-service/.env`. Set
development values in those ignored files, including a local Postgres password and real
Supabase credentials for the Node backend. Start the stack with one command:

```sh
docker compose up --build
```

This starts the Node backend, local PostgreSQL, and the reminder service. On the first
database initialization, Compose applies the local-only compatibility setup and
`shubhstra-reminder-service/db/schema.sql`. Later changes to init scripts do not run
automatically against an existing volume. The local auth schema is only a stub for schema
compatibility; local PostgreSQL does not provide Supabase Auth or its REST API. The Node
backend still needs a Supabase project URL and server credentials. Never run
`shubhstra-reminder-service/db/000_local_supabase_roles.sql` on Supabase.

## Environment variables

### Local Docker Compose

| Variable | Required | Notes |
| --- | --- | --- |
| `POSTGRES_DB` | Optional | Defaults to `shubhstra_reminders`. |
| `POSTGRES_USER` | Optional | Defaults to `shubhstra`. |
| `POSTGRES_PASSWORD` | Yes | Set a local-only password in the ignored root `.env` file. |
| `POSTGRES_PORT` | Optional | Host port for PostgreSQL; defaults to `5432`. |
| `BACKEND_PORT` | Optional | Host port for the Node backend; defaults to `3000`. |
| `REMINDER_PORT` | Optional | Host port for the reminder service; defaults to `8080`. |

### Node backend on Render

| Variable | Required | Notes |
| --- | --- | --- |
| `PORT` | Platform-provided | Render supplies the listening port. |
| `NODE_VERSION` | Blueprint-set | Pinned to `20.19.0` for the backend build/runtime. |
| `NODE_ENV` | Yes | Set to `production`. |
| `WEBHOOK_VERIFY_TOKEN` | Yes, secret | Meta webhook verification challenge. |
| `META_APP_SECRET` | Yes, secret | Verifies webhook POST signatures. |
| `SUPABASE_URL` | Yes | Supabase project URL. |
| `SUPABASE_SERVICE_ROLE_KEY` | Yes, secret | Server-only; bypasses RLS. |
| `ADMIN_EMAILS` | Yes | Comma-separated admin email allowlist. |
| `WHATSAPP_TOKEN` | Yes, secret | Backend WhatsApp Cloud API credential. |
| `PHONE_NUMBER_ID` | Yes | WhatsApp Cloud API phone number ID. |
| `GEMINI_API_KEY` | Optional, secret | Needed only for AI features. |
| `USE_JAVA_REMINDERS` | Yes | Keep `false` until the reminder service and schema are ready, then set `true`. |

### Reminder service on Render

| Variable | Required | Notes |
| --- | --- | --- |
| `PORT` | Platform-provided | Render supplies it; the container binds to this value. |
| `DB_URL` | Yes | JDBC URL for the Supabase direct connection or session pooler. |
| `DB_USER`, `DB_PASSWORD` | Yes | Database credentials for that connection. |
| `SUPABASE_URL` | Yes | Project URL used to validate the JWT issuer. |
| `SUPABASE_JWKS_URL` | Recommended | JWKS endpoint; accepts ES256/RS256. |
| `SUPABASE_JWT_SECRET` | Optional, secret | Legacy HS256 mode only; leave unset when using JWKS. |
| `ALLOWED_ORIGINS` | Yes for browser clients | Exact comma-separated dashboard origins; no wildcard. |
| `WHATSAPP_TOKEN`, `PHONE_NUMBER_ID` | Fallback | Used only when doctor-specific WhatsApp credentials are unavailable. |
| `WHATSAPP_API_VERSION` | Optional | Defaults to `v18.0`. |
| `WHATSAPP_CONNECT_TIMEOUT`, `WHATSAPP_READ_TIMEOUT` | Optional | Defaults to `5s` and `10s`. |
| `WORKER_BATCH_SIZE`, `WORKER_LEASE_SECONDS`, `WORKER_POLL_DELAY_MS` | Optional | Worker tuning; defaults are `3`, `60`, and `5000`. |
| `WORKER_ID` | Optional | Defaults to the host name plus a generated UUID. |
| `RETRY_BASE_SECONDS`, `RETRY_CAP_SECONDS` | Optional | Defaults to `30` and `3600`. |
| `DOCTOR_CACHE_TTL` | Optional | Defaults to `60s`. |
| `ALLOW_EMAIL_FALLBACK` | Optional | Keep `false`; UUID subject matching is preferred. |

Use the Supabase **session pooler** or direct database connection for `DB_URL`, with SSL
enabled as required by Supabase. Do not use transaction-pooling mode: worker claims use
PostgreSQL row locks and `FOR UPDATE SKIP LOCKED`, which need a stable session/connection
for the transaction. Keep `DB_URL`, `DB_USER`, and `DB_PASSWORD` in Render's secret
settings.

### Dashboard on Vercel

| Variable | Required | Notes |
| --- | --- | --- |
| `NEXT_PUBLIC_SUPABASE_URL` | Yes | Supabase project URL. |
| `NEXT_PUBLIC_SUPABASE_ANON_KEY` | Yes | Public anon key; database access must remain protected by RLS. |
| `NEXT_PUBLIC_API_URL` | Yes | Render backend URL, for example `https://shubhstra-backend.onrender.com`. |
| `NEXT_PUBLIC_REMINDER_API_URL` | Yes | Render reminder-service URL, for example `https://shubhstra-reminder-service.onrender.com`. |
| `SUPABASE_SERVICE_ROLE_KEY` | Yes, secret | Server-side only; do not prefix with `NEXT_PUBLIC_`. |
| `ADMIN_EMAILS` | Yes | Comma-separated allowlist for doctor account creation. |

In Vercel, set the Root Directory to `shubhstra-dashboard`, framework preset to Next.js,
install command to `npm ci`, build command to `npm run build`, and Node.js version to
20.x. Add the variables to the Production environment (and Preview/Development only if
those deployments should access the corresponding services). The backend currently
allows the production origin `https://shubhstra-dashboard.vercel.app`; if using a custom
Vercel domain, update the backend CORS allowlist before switching the dashboard URL.

## Deployment order

1. Prepare Supabase: apply `shubhstra-reminder-service/db/schema.sql` to a new project,
   or use reviewed migrations for an existing database. Do not apply the local-only
   `000_local_supabase_roles.sql` file to Supabase.
2. Deploy the reminder service from the `render.yaml` Blueprint. Supply a session-pooler
   or direct database connection, Supabase URL/JWKS, and required WhatsApp credentials.
   Wait for `/actuator/health` to report `UP`.
3. Deploy `shubhstra-backend` from the Blueprint with `USE_JAVA_REMINDERS=false`. Set
   server-only Meta, Supabase, and WhatsApp values in Render; verify `/health`.
4. Configure and deploy the dashboard on Vercel with the public Supabase key and both
   service URLs. Keep the Supabase service-role key server-only.
5. Run the smoke checks below. Only then change the backend's
   `USE_JAVA_REMINDERS` to `true` and redeploy it.

## Smoke-test checklist

- [ ] Render reports the backend `/health` endpoint healthy.
- [ ] Render reports the reminder service `/actuator/health` healthy and the service can
      connect to Supabase using the configured connection mode.
- [ ] Meta webhook verification GET succeeds; a signed test webhook POST is accepted and
      an invalid signature is rejected.
- [ ] Dashboard sign-in works; patient and appointment views remain doctor-scoped.
- [ ] Unauthenticated reminder API requests are rejected and a valid doctor token can
      access only that doctor's reminder data.
- [ ] With Java reminders enabled, enqueue a test reminder for a test clinic/number and
      verify the outbox reaches `SENT` (or expected retry/dead-letter state) without
      creating duplicate events. Do not test with real patient data.
- [ ] Confirm Vercel's production origin is in the reminder service's `ALLOWED_ORIGINS`.

## Render free-instance caveat

Free Render instances sleep after 15 minutes without inbound activity. The reminder
worker runs its polling loop inside the service, but that background loop does not keep a
free web service awake; delivery pauses while it sleeps and queued reminders wait until
the instance wakes. Use an always-on paid instance for reliable production reminder
processing. The backend can also have cold starts on a free plan.
