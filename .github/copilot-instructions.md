# shubhstra-reminder-service

## Purpose
Reliable reminder/notification worker for the Shubhstra WhatsApp clinic platform.
A Node.js backend (Render) enqueues events into a Postgres (Supabase) outbox table. This Spring Boot
service claims those events and sends them through the WhatsApp Cloud API with idempotency, retries
with exponential backoff, and dead-lettering. It also exposes doctor-scoped REST endpoints used by a
Next.js dashboard (Vercel).

## Stack
Java 17, Spring Boot 3.x, Maven, Spring Data JPA (+ JdbcTemplate/native SQL where needed),
PostgreSQL (Supabase), Spring Security OAuth2 Resource Server, Actuator, JUnit 5, Mockito, AssertJ.

## Rules
- Base package: com.shubhstra.reminder. Layers: controller, service, repository, domain, notification, security, exception.
- Controller -> Service -> Repository only. Controllers never touch repositories. Use DTOs (records) for API; never expose JPA entities.
- Constructor injection only. No field @Autowired. No Lombok (plain Java so I can explain every line).
- All config via application.yml + environment variables. NEVER hard-code secrets, tokens or URLs.
- Never log access tokens or full phone numbers (mask to last 4 digits) or full message bodies.
- Javadoc on every public service method explaining WHY (not just what). Comment non-obvious SQL.
- Unit tests for every service class using JUnit 5 + Mockito + AssertJ. Test names: should_X_when_Y.
- Keep classes small and focused. Prefer clarity over cleverness.
- After generating code, ALWAYS add a short "Design notes" section in plain English: what you built,
  why this approach, trade-offs, and what could go wrong. I must be able to explain it in an interview.