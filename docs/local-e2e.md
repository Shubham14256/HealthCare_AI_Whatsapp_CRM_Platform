# Local reminder end-to-end test

This walkthrough uses a fresh Supabase project and the real session pooler. It sends no
WhatsApp messages: the reminder service runs in LOG mode and returns synthetic provider
IDs. Use only a test doctor and synthetic patient data.

## 1. Prepare Supabase

In the Supabase SQL Editor, run these scripts in order:

1. `shubhstra-reminder-service/db/schema.sql`
2. `shubhstra-reminder-service/db/seed.sql`

Do **not** run `shubhstra-reminder-service/db/000_local_supabase_roles.sql` on Supabase.
That file only creates compatibility roles and an `auth.uid()` stub for disposable local
PostgreSQL tests.

For the Java service's `DB_URL`, select the **Session pooler** connection string in
Supabase's Connect settings. Use its host, port `5432`, and database `postgres` in JDBC
form, and set `DB_USER` to the pooler username (usually `postgres.<project-ref>`).
Keep the database password in an environment variable. Do not use the transaction pooler
for this worker; its claim-and-lease operations rely on PostgreSQL session behavior.

## 2. Link the seeded doctor to a test Auth user

Create and verify a test user in Supabase Authentication. Copy that user's Auth UUID, then
run the following in the SQL Editor, replacing both placeholders:

```sql
UPDATE public.doctors
SET auth_user_id = '<auth.users UUID>'::uuid,
    email = '<test doctor email>'
WHERE id = '00000000-0000-4000-8000-000000000001';
```

The seeded patient and appointment IDs are `00000000-0000-4000-8000-000000000002` and
`00000000-0000-4000-8000-000000000003`. The appointment is synthetic and future-dated.
The doctor row must be linked to the Auth user whose access token you use for the API
checks below.

## 3. Configure and start the applications

Copy the root and dashboard environment examples to `.env` and `.env.local`, respectively.
Configure the root backend with the Supabase URL and server-only service-role key, then set
`USE_JAVA_REMINDERS=true`. Configure the dashboard with the same project URL, its public
anon key, `NEXT_PUBLIC_API_URL=http://localhost:3000`, and
`NEXT_PUBLIC_REMINDER_API_URL=http://localhost:8080`. Fill the other required backend
settings from the README's Environment variables section; webhook credentials can be
development placeholders unless you are testing incoming webhooks.

Start the Node backend from the repository root in one terminal:

```powershell
npm ci
npm run dev
```

Start the dashboard in another terminal:

```powershell
Set-Location shubhstra-dashboard
npm ci
npm run dev -- --port 3001
```

Start the reminder service from `shubhstra-reminder-service` in a third PowerShell
terminal. Replace the pooler host, project ref, and password with your own values. Leave
WhatsApp credentials unset for this walkthrough:

```powershell
Set-Location shubhstra-reminder-service
$env:DB_URL = 'jdbc:postgresql://<session-pooler-host>:5432/postgres?sslmode=require'
$env:DB_USER = 'postgres.<project-ref>'
$env:DB_PASSWORD = '<session-pooler-password>'
$env:SUPABASE_URL = 'https://<project-ref>.supabase.co'
$env:SUPABASE_JWKS_URL = 'https://<project-ref>.supabase.co/auth/v1/.well-known/jwks.json'
$env:ALLOWED_ORIGINS = 'http://localhost:3001'
$env:SPRING_PROFILES_ACTIVE = 'local'
$env:NOTIFICATION_MODE = 'LOG'
$env:NOTIFICATION_FAKE_FAILURE = 'OFF'
$env:WORKER_POLL_DELAY_MS = '1000'
mvn spring-boot:run
```

Spring Boot reads process environment variables; it does not automatically load the
worker's `.env` file. LOG mode masks the recipient, logs the template name, and records
a synthetic `log-...` provider ID without contacting WhatsApp.

## 4. Enqueue and verify a successful reminder

For a deterministic immediate test, enqueue one event directly through the same Supabase
RPC used by the Node backend. Run this in the Supabase SQL Editor and replace the
idempotency key with a unique value each time you repeat the walkthrough:

```sql
SELECT public.enqueue_reminder_event(
    '00000000-0000-4000-8000-000000000001'::uuid,
    '00000000-0000-4000-8000-000000000002'::uuid,
    '00000000-0000-4000-8000-000000000003'::uuid,
    'APPOINTMENT_REMINDER',
    '{
      "templateName": "appointment_reminder",
      "languageCode": "en",
      "components": [{
        "type": "body",
        "parameters": [
          {"type": "text", "text": "{{patientName}}"},
          {"type": "text", "text": "Local E2E appointment"},
          {"type": "text", "text": "{{clinicName}}"}
        ]
      }]
    }'::jsonb,
    now(),
    'local-e2e:success:replace-with-unique-value'
);
```

The worker should claim the event on its next poll. Its logs should show the
`appointment_reminder` template with a masked recipient (for the demo phone, ending in
`0102`) and a `Reminder event ... sent` message. Confirm the outbox state:

```sql
SELECT id, status, attempts, next_attempt_at, provider_message_id, last_error
FROM public.reminder_outbox
WHERE idempotency_key LIKE 'local-e2e:%'
ORDER BY created_at DESC;
```

`provider_message_id` should begin with `log-`; the row should be `SENT`. No message was
sent to WhatsApp.

## 5. Exercise retryable and permanent failures

The fake-failure switch is accepted only with `SPRING_PROFILES_ACTIVE=local`. It throws
the selected failure before any provider request. Stop the worker with Ctrl+C before
changing the switch; then restart it with:

```powershell
$env:NOTIFICATION_MODE = 'LOG'
$env:NOTIFICATION_FAKE_FAILURE = 'RETRYABLE'
mvn spring-boot:run
```

Enqueue another event using a new idempotency key such as
`local-e2e:retry:replace-with-unique-value`. After the first attempt, a retryable failure
returns the row to `PENDING`, increments `attempts`, and sets `last_error`. Stop the worker
before its next retry. To let that event recover, set `NOTIFICATION_FAKE_FAILURE=OFF`,
restart the worker, and wait until `next_attempt_at`; it should then become `SENT`.

To demonstrate a permanent failure, stop the worker, set the switch to `PERMANENT`, and
restart it:

```powershell
$env:NOTIFICATION_MODE = 'LOG'
$env:NOTIFICATION_FAKE_FAILURE = 'PERMANENT'
mvn spring-boot:run
```

Enqueue a third event with a unique key such as
`local-e2e:permanent:replace-with-unique-value`. It should move directly to `DEAD`.
Verify outbox and dead-letter state:

```sql
SELECT id, status, attempts, last_error
FROM public.reminder_outbox
WHERE idempotency_key LIKE 'local-e2e:%'
ORDER BY created_at DESC;

SELECT d.outbox_id, d.type, d.attempts, d.last_error, d.moved_at
FROM public.reminder_dead_letter AS d
JOIN public.reminder_outbox AS o ON o.id = d.outbox_id
WHERE o.idempotency_key LIKE 'local-e2e:%'
ORDER BY d.moved_at DESC;
```

Turn the switch back off after the demo. Never set `NOTIFICATION_FAKE_FAILURE` in a
deployed environment; the application rejects it unless the `local` profile is active.

## 6. Call the doctor-scoped reminder API

Sign in as the linked test doctor and obtain a real Supabase access token from the Auth
session. Treat it as a secret; do not commit it or put it in `.env` files. In PowerShell,
set it for the current terminal and call the API:

```powershell
$env:SUPABASE_ACCESS_TOKEN = '<test doctor Supabase access token>'
curl.exe -i -H "Authorization: Bearer $env:SUPABASE_ACCESS_TOKEN" `
  "http://localhost:8080/api/v1/reminders?status=SENT&page=0&size=20"
curl.exe -i -H "Authorization: Bearer $env:SUPABASE_ACCESS_TOKEN" `
  "http://localhost:8080/api/v1/reminders/dead-letter?page=0&size=20"
```

The service validates the JWT and scopes results to the doctor linked by
`doctors.auth_user_id`. These endpoints return `401` without a valid token.

## PostgreSQL integration tests

The repository's Layer 1 suite uses the actual schema in a disposable PostgreSQL 16
Testcontainers instance. With Docker running, execute
`.github/integration-tests/run-layer1-tests.ps1` on Windows or
`.github/integration-tests/run-layer1-tests.sh` on Unix.
