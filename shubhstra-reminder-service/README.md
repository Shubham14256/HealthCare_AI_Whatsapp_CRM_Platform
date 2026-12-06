# Shubhstra Reminder Service

Spring Boot 3 / Java 17 service for processing reminder events from a PostgreSQL outbox. The Node.js
backend writes events to `reminder_outbox`; this service claims due events with expiring leases and
sends WhatsApp template notifications. Transient failures use exponential backoff with jitter;
permanent failures and exhausted retries are moved transactionally to `reminder_dead_letter`.
The REST API uses stateless Supabase JWT authentication and resolves doctor ownership from the
verified JWT subject (`sub`) matched to `doctors.auth_user_id`. Clients cannot provide a doctor ID.

## Run locally

Requirements: Java 17, Maven, and Docker Compose.

1. Start PostgreSQL and initialize its schema:

   ```powershell
   docker compose up -d postgres
   ```

   Compose mounts the local role setup, outbox tables, and enqueue function into the local
   PostgreSQL container. They run only when PostgreSQL initializes a new data volume; apply
   later local SQL changes manually to an existing database.
   **`db/000_local_supabase_roles.sql` is local-only and must never be run on Supabase.**
   Supabase manages its own `anon`, `authenticated`, and `service_role` roles.
2. Set the database environment variables if using non-default local credentials:

   ```powershell
   $env:DB_URL = "jdbc:postgresql://localhost:5432/shubhstra_reminders"
   $env:DB_USER = "shubhstra"
   $env:DB_PASSWORD = "shubhstra"
   $env:SUPABASE_URL = "https://your-project.supabase.co"
   $env:SUPABASE_JWKS_URL = "https://your-project.supabase.co/auth/v1/.well-known/jwks.json"
   $env:ALLOWED_ORIGINS = "http://localhost:3001"
   ```
3. Start the service:

   ```powershell
   mvn spring-boot:run
   ```

   The application listens on `http://localhost:8080` by default; override with `PORT`.
   Check `http://localhost:8080/health` without authentication, or send a Supabase bearer token to
   `http://localhost:8080/api/v1/reminders/ping`.
4. Run tests with `mvn test`.

The database URL, username, password, and application port can be supplied through `DB_URL`,
`DB_USER`, `DB_PASSWORD`, and `PORT`. The Hikari pool is capped at five connections for Supabase.

The worker can be tuned with `WORKER_BATCH_SIZE`, `WORKER_LEASE_SECONDS`, `WORKER_POLL_DELAY_MS`,
and `WORKER_ID`. WhatsApp uses doctor-specific credentials when both are configured, otherwise set
`WHATSAPP_TOKEN` and `PHONE_NUMBER_ID`; `WHATSAPP_API_VERSION` defaults to `v18.0`.
Retry timing can be tuned with `RETRY_BASE_SECONDS` and `RETRY_CAP_SECONDS`.
The worker defaults to a batch size of 3 and WhatsApp read timeout of 10 seconds. It renews each
row's lease immediately before sending. Appointment reminders are revalidated against appointment
status and time; cancelled, completed, or overdue appointments are marked `SKIPPED`. On successful
appointment/recall sends, the related `reminder_sent` or `last_recall_sent` field is updated in the
same transaction as the outbox `SENT` state.

With `USE_JAVA_REMINDERS=true`, outbox payloads must not include phone numbers or patient/clinic
names. The Node backend stores `{{patientName}}` and `{{clinicName}}` placeholders, and the worker
loads those values from the patient and doctor records immediately before delivery.

## API security

`GET /health` and `GET /actuator/health` are public. Every `/api/**` route requires a Supabase JWT
with the expected issuer, an unexpired `exp`, and the `authenticated` audience. When
`SUPABASE_JWKS_URL` is set, the decoder accepts only ES256 and RS256 signatures from that JWKS.
Otherwise it uses legacy HS256 with `SUPABASE_JWT_SECRET` (at least 32 UTF-8 bytes). Never set a
JWKS URI for an HS-only project; the HS secret is ignored whenever JWKS mode is active.
`SUPABASE_URL` must be the project base URL without a trailing slash. Doctor lookup uses the JWT
`sub` UUID against `doctors.auth_user_id`. Email matching is a migration-only fallback and stays
disabled unless `ALLOW_EMAIL_FALLBACK=true`; leave it false for normal operation. Doctor lookup
results are cached for `DOCTOR_CACHE_TTL` (60 seconds by default). `ALLOWED_ORIGINS` is a
comma-separated list of exact browser origins; no wildcard origins are enabled.

The reminders endpoint supports `status`, `page` (default 0), and `size` (default 20, maximum 100).
For example: `GET /api/v1/reminders?status=DEAD&page=0&size=20`.
`POST /api/v1/reminders/{id}/retry` retries only the current doctor's `DEAD` or `FAILED` event.
An event owned by another doctor returns 404, just like an unknown event.

## Render deployment

Use the repository's [deployment guide](../docs/deploy.md) and `render.yaml` Blueprint
to create the Docker Web Service. Configure:

- `DB_URL`, `DB_USER`, `DB_PASSWORD`
- `WHATSAPP_TOKEN`, `PHONE_NUMBER_ID`
- `SUPABASE_URL`, `SUPABASE_JWKS_URL` (recommended; ES256/RS256 JWKS mode)
- Or `SUPABASE_JWT_SECRET` (legacy HS256 only when `SUPABASE_JWKS_URL` is unset)
- `ALLOW_EMAIL_FALLBACK` (optional; defaults to `false`)
- `ALLOWED_ORIGINS` (comma-separated exact dashboard origins)
- `PORT` (Render supplies this)

The container health check uses `/actuator/health`. Keep JWT signing secrets in Render's
environment settings, never in the Dockerfile or source control.

Use the PostgreSQL direct connection or session-mode pooler for this worker. Do not use
transaction-pooling mode: worker claiming relies on PostgreSQL row locks with `FOR UPDATE SKIP LOCKED`,
and the service's prepared-statement behavior must remain compatible with the selected connection mode.

Delivery is at-least-once: if WhatsApp accepts a message but recording `SENT` fails, the lease can
expire and another worker may send it again. The idempotency key prevents duplicate outbox rows,
while the worker's `SENT` check prevents sending rows already completed in the database; neither
can close the provider-accepted/database-update failure window.
