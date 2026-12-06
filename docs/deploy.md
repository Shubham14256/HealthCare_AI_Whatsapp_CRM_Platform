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

The Render Blueprint uses `sync: false` for credentials and project-specific values, so
they are prompted for during Blueprint creation and are not stored in this repository.
`PORT` is assigned by Render. `TZ` is a runtime setting, not a credential.

### Node backend on Render

| Variable | Required | Purpose / source |
| --- | --- | --- |
| `PORT` | Render-provided | HTTP port; `server.js` defaults to `3000` locally. |
| `NODE_VERSION` | Blueprint-set | Node runtime version (`20.19.0`). |
| `NODE_ENV` | Yes | Set to `production`. |
| `TZ` | Yes | Set to `Asia/Kolkata` for Node cron/date handling. |
| `WEBHOOK_VERIFY_TOKEN` | Yes, secret | Required by `server.js` at startup; verifies Meta webhook challenges. |
| `META_APP_SECRET` | Yes, secret | Verifies signed Meta webhook POST requests. |
| `SUPABASE_URL` | Yes | Supabase project URL. |
| `SUPABASE_SERVICE_ROLE_KEY` | Yes, secret | Server-side Supabase access; bypasses RLS. |
| `ADMIN_EMAILS` | Yes | Comma-separated admin email allowlist. |
| `WHATSAPP_TOKEN` | Yes for backend delivery, secret | Backend WhatsApp Cloud API access token. |
| `PHONE_NUMBER_ID` | Yes for backend delivery | WhatsApp Cloud API phone-number ID. |
| `GEMINI_API_KEY` | Optional, secret | Used only by AI features. |
| `USE_JAVA_REMINDERS` | Yes | Blueprint sets `false`; set `true` only after the worker and outbox are verified. |

### Java reminder service on Render

| Variable | Required | Purpose / source |
| --- | --- | --- |
| `PORT` | Render-provided | Spring binds to `${PORT:8080}`. |
| `DB_URL` | Yes, secret setting | JDBC URL for Supabase direct or session-pooler PostgreSQL. |
| `DB_USER` | Yes, secret setting | Database or session-pooler username. |
| `DB_PASSWORD` | Yes, secret | Database password. |
| `SUPABASE_URL` | Yes | Used to validate the JWT issuer (`<SUPABASE_URL>/auth/v1`). |
| `SUPABASE_JWKS_URL` | Recommended | Supabase JWKS endpoint; the service allows ES256/RS256. |
| `SUPABASE_JWT_SECRET` | Optional, secret | Legacy HS256 alternative; leave unset when using JWKS. |
| `ALLOWED_ORIGINS` | Required for browser API calls | Exact comma-separated Vercel origins; no wildcard. |
| `NOTIFICATION_MODE` | Yes | Blueprint sets `LOG` so deploy verification cannot send WhatsApp messages. Use `WHATSAPP` only when intentionally enabling delivery. |
| `WHATSAPP_TOKEN` | Optional fallback, secret | Used only if the doctor has no WhatsApp token. |
| `PHONE_NUMBER_ID` | Optional fallback | WhatsApp Cloud API phone-number ID. |
| `WHATSAPP_API_VERSION` | Optional | Defaults to `v18.0`. |
| `WHATSAPP_CONNECT_TIMEOUT`, `WHATSAPP_READ_TIMEOUT` | Optional | Defaults to `5s` and `10s`. |
| `NOTIFICATION_FAKE_FAILURE` | Do not set on Render | Defaults to `OFF`; simulated failures require Spring profile `local`. |
| `WORKER_BATCH_SIZE` | Optional | Defaults to `3`; lower it to `1` if memory pressure occurs. |
| `WORKER_LEASE_SECONDS` | Optional | Defaults to `60`. |
| `WORKER_POLL_DELAY_MS` | Optional | Defaults to `5000`. |
| `WORKER_ID` | Optional | Defaults to host name plus a generated UUID. |
| `RETRY_BASE_SECONDS`, `RETRY_CAP_SECONDS` | Optional | Defaults to `30` and `3600`. |
| `DOCTOR_CACHE_TTL` | Optional | Defaults to `60s`. |
| `ALLOW_EMAIL_FALLBACK` | Optional | Defaults to `false`; keep disabled unless legacy email identity is required. |
| `TZ` | Yes | Blueprint sets `Asia/Kolkata`. |
| `JAVA_TOOL_OPTIONS` | Dockerfile-set | Fixed in the image for the 512 MB free instance; do not override in Render. |

Use the Supabase **Session pooler** on port `5432` or a direct database connection. For
the session pooler, the JDBC form is
`jdbc:postgresql://<pooler-host>:5432/postgres?sslmode=require` and the username is
typically `postgres.<project-ref>`. Do not use transaction-pooling mode for this worker:
claims use PostgreSQL transactions, row locks, and `FOR UPDATE SKIP LOCKED`. If the
database rejects connections, also check the pooler host, username, TLS option, and the
service's three-connection maximum.

### Dashboard on Vercel

| Variable | Required | Purpose / source |
| --- | --- | --- |
| `NEXT_PUBLIC_SUPABASE_URL` | Yes | Supabase project URL. |
| `NEXT_PUBLIC_SUPABASE_ANON_KEY` | Yes | Public anon key; RLS must remain enabled. |
| `NEXT_PUBLIC_API_URL` | Yes | Render backend URL, e.g. `https://shubhstra-backend.onrender.com`. |
| `NEXT_PUBLIC_REMINDER_API_URL` | Yes | Render worker URL, e.g. `https://shubhstra-reminder-service.onrender.com`. |
| `SUPABASE_SERVICE_ROLE_KEY` | Yes, secret | Server-side doctor provisioning only; never prefix it with `NEXT_PUBLIC_`. |
| `ADMIN_EMAILS` | Yes | Comma-separated allowlist for doctor account creation. |

In Vercel, set **Root Directory** to `shubhstra-dashboard`, framework preset to
**Next.js**, install command to `npm ci`, build command to `npm run build`, and Node.js
version to `20.x`. Set the variables for Production; add Preview/Development values only
when those deployments should reach the corresponding services.

## Supabase Auth URL configuration

In Supabase **Authentication → URL Configuration**, set the Site URL to the deployed
dashboard origin, normally `https://shubhstra-dashboard.vercel.app`. Add redirect URLs
for `https://shubhstra-dashboard.vercel.app/**` and `http://localhost:3001/**`. If using
a custom production domain, add its `/**` URL and make it the Site URL. Add each required
Vercel Preview hostname explicitly, or use a narrowly scoped wildcard matching the
project's actual Vercel preview domain; do not allow arbitrary domains. These settings
are needed for Auth email links and future password-reset/redirect flows.

The Node backend's CORS allowlist is currently defined in `src/app.js` (localhost and
`https://shubhstra-dashboard.vercel.app`); it is not controlled by an environment
variable. The Java service uses `ALLOWED_ORIGINS`.

## Deployment order

1. Prepare Supabase: apply `shubhstra-reminder-service/db/schema.sql` to a new project,
   or use reviewed migrations for an existing database. Do not apply the local-only
   `000_local_supabase_roles.sql` file to Supabase. Configure the Session pooler details
   for the Java service.
2. Deploy the Render Blueprint. Enter each `sync: false` value in Render's secret/config
   settings. The initial safe defaults are `NOTIFICATION_MODE=LOG` and
   `USE_JAVA_REMINDERS=false`; they avoid real WhatsApp sends and keep Node reminder
   routing unchanged.
3. Configure and deploy the dashboard on Vercel with Root Directory
   `shubhstra-dashboard`, the public Supabase key, and both Render service URLs.
4. Configure Supabase Auth Site URL and redirect URLs as described above.
5. Run the smoke checks. To enable Java delivery later, set
   `NOTIFICATION_MODE=WHATSAPP` with valid provider credentials, test the worker, then
   change `USE_JAVA_REMINDERS=true` on the backend and redeploy it. On free instances
   this is best-effort only; see the free-instance and UptimeRobot notes below.

## Smoke-test checklist

- [ ] Render reports the backend `/health` endpoint healthy.
- [ ] Render reports the reminder service `/actuator/health` healthy. This liveness
      endpoint does not query the database.
- [ ] `GET /actuator/health/readiness` returns `200` with `{"status":"UP"}` when the
      database is reachable, and `503` with `{"status":"DOWN"}` when it is not.
- [ ] Meta webhook verification GET succeeds; a signed test webhook POST is accepted and
      an invalid signature is rejected.
- [ ] Dashboard sign-in works; patient and appointment views remain doctor-scoped.
- [ ] Unauthenticated reminder API requests are rejected and a valid doctor token can
      access only that doctor's reminder data.
- [ ] With Java reminders enabled, enqueue a test reminder for a test clinic/number and
      verify the outbox reaches `SENT` (or expected retry/dead-letter state) without
      creating duplicate events. Do not test with real patient data.
- [ ] Confirm Vercel's production origin is in the reminder service's `ALLOWED_ORIGINS`.

## UptimeRobot for the Java service

To reduce free-instance spin-down for the worker, create an UptimeRobot **HTTP(s)**
monitor for `https://shubhstra-reminder-service.onrender.com/actuator/health`, with a
5-minute interval and a successful HTTP response as the condition. This endpoint is
deliberately DB-free; use `/actuator/health/readiness` when you specifically need to
check database connectivity. A sleeping instance may take over a minute to wake, so the
first probe after idle can time out.

Do not add an UptimeRobot monitor for the backend by default. Render's Free plan has
750 free instance-hours per month; keeping both services continuously warm can consume
that shared allowance quickly. A 5-minute Java monitor alone can use about 720 hours in
a month. Let the backend spin down and wake on actual dashboard/webhook traffic. This is
a best-effort workaround, not an uptime guarantee; use a paid instance for production
delivery guarantees.

## Render Free instance caveats

Free Render instances sleep after 15 minutes without inbound activity. The reminder
worker's background polling does not count as inbound activity; without the Java
UptimeRobot monitor, delivery pauses while it sleeps and queued reminders wait until the
next request wakes it. The Java image caps heap at 256 MB and the Hikari pool at three
connections for the 512 MB instance. Free instances can still cold-start slowly and are
not suitable for guaranteed/low-latency production reminders.

## Troubleshooting

### Java service restarts with an out-of-memory error

The image uses `-Xmx256m`, `-XX:MaxMetaspaceSize=128m`, Serial GC, and 512 KB thread
stacks. The remaining memory is needed for native buffers, JVM code cache, and the
operating system. Check Render memory graphs and logs, keep `WORKER_BATCH_SIZE` small
(try `1`), and avoid increasing heap on a 512 MB instance. `-XX:+ExitOnOutOfMemoryError`
intentionally terminates the process so Render can restart it; recurring OOMs need a
larger plan or reduced workload.

### Cold start takes 60 seconds or longer

Render Free instances sleep after 15 minutes of inactivity. The first request may wait
for the instance to start; retry after the health check begins. The Docker health check
allows a 60-second start period. UptimeRobot can keep the Java service warm, but can
itself time out during a cold start. The Node backend is intentionally not kept warm.

### Browser reports a CORS error

Use the exact dashboard origin (scheme and host, no trailing slash) in Java
`ALLOWED_ORIGINS`. The Node backend currently hard-codes its CORS origins in
`src/app.js`; add a custom Vercel domain there if one is used. Do not use `*` with
authorization headers. Check browser preflight requests and make sure requests target
the Render URLs from Vercel environment variables.

### Reminder API returns 401 for a Supabase token

The Java service verifies asymmetric Supabase tokens with `SUPABASE_JWKS_URL` and only
accepts ES256/RS256 in that mode. `SUPABASE_JWT_SECRET` is a legacy HS256 alternative
and is used only when JWKS is unset. Use a token from the same project as `SUPABASE_URL`,
confirm its issuer is `<SUPABASE_URL>/auth/v1` and audience is `authenticated`, and
check that the configured verifier matches the token's signing algorithm. Prefer JWKS;
do not configure an unrelated legacy secret alongside the JWKS endpoint.

### Supabase pooler connection fails

Use the **Session pooler** host on port `5432` (or a direct connection), a JDBC URL with
`?sslmode=require`, and the pooler username shown by Supabase, commonly
`postgres.<project-ref>`. Do not use transaction-pooling mode for worker claims. Confirm
that the database name is `postgres`, the password is in Render's `DB_PASSWORD` setting,
and the service is not exceeding its three-connection Hikari limit.
