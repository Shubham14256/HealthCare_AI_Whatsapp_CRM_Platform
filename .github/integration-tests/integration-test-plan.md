# Layer 1 Integration Test Plan

## Coverage review

The reminder service already implements PostgreSQL-backed claiming with
`FOR UPDATE SKIP LOCKED`, expired-lease recovery, an idempotent enqueue function,
and transactional dead-letter movement. Existing tests are unit tests; none exercise
these behaviors against PostgreSQL.

The notification sender currently calls WhatsApp directly and has no LOG mode or
local failure switch. There is no local end-to-end guide.

## Strategy

Use the real `db/schema.sql` against a PostgreSQL 16 Testcontainers instance. Apply
`db/000_local_supabase_roles.sql` first only inside that disposable container because
the schema references Supabase roles and `auth.uid()`. Tests call the application's
Spring Data repository and transactional state repository; enqueue tests invoke the
schema's real `enqueue_reminder_event` function.

## Components and scenarios

- `OutboxRepository.claimBatch`
  - Two simultaneous workers claiming one due event must return disjoint results;
    only one worker may receive the event.
  - A `PROCESSING` event with an expired lease must be reclaimable by another worker.
- `enqueue_reminder_event`
  - Repeated calls with the same idempotency key must return one event ID and persist
    exactly one row.
- `OutboxStateRepository.moveToDeadLetter`
  - Force the outbox state update to fail after the dead-letter insert and verify the
    transaction rolls both writes back.
- `WhatsAppNotificationSender`
  - Verify missing credentials select LOG by default, the recipient is masked, and a
    synthetic provider ID is returned.
  - Verify retryable and permanent simulated failures are available only in the
    `local` Spring profile.

## Dependencies and execution

- Java 17 and Maven.
- Docker daemon available to Testcontainers.
- Test dependencies: Testcontainers JUnit Jupiter and PostgreSQL modules.
- Integration test class suffix: `L1Test`; JUnit tags: `integration` and `Layer1`.
- Run with `mvn -B -Pintegration-tests test-compile failsafe:integration-test failsafe:verify`
  from `shubhstra-reminder-service`, or use the checked-in Layer 1 runner scripts.

## Acceptance criteria

- All four PostgreSQL scenarios pass against the actual schema on PostgreSQL 16.
- Existing unit tests continue to pass without Docker.
- Tests use the application's repository/state classes and do not mock PostgreSQL.
- The normal `mvn verify` lifecycle does not run the Docker-dependent integration tests.
