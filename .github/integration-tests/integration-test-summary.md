# Layer 1 Integration Test Summary

## Tests added

`shubhstra-reminder-service/src/test/java/com/shubhstra/reminder/repository/OutboxReliabilityL1Test.java`
uses Testcontainers PostgreSQL 16, the actual `db/schema.sql` and `db/seed.sql`, and the
application's repository/state classes to cover:

- Concurrent claims do not return the same due row to two workers.
- A row with an expired processing lease is reclaimable.
- The schema's `enqueue_reminder_event` function returns one row for a repeated
  idempotency key.
- A forced failure after inserting a dead-letter row rolls back both the dead-letter
  insert and outbox transition.

The class is tagged `integration` and `Layer1`, and uses the `L1Test` suffix. The
`integration-tests` Maven profile runs it through Failsafe; ordinary `mvn verify` excludes
the Docker-dependent class.

## Results

- Reminder-service unit/build verification: **63 tests passed, 0 failures, 0 errors**.
  The local machine has JDK 26, which exceeds the bundled Byte Buddy support level, so the
  run used `-DargLine=-Dnet.bytebuddy.experimental=true`. CI uses the project's supported
  JDK 17 and does not need that local compatibility flag.
- PostgreSQL integration tests: the test class was discovered and compiled, but the
  container could not start because Docker is unavailable on this machine. The four
  database scenarios therefore remain unexecuted locally and must pass in Docker-enabled
  CI before treating the integration suite as verified.

## Coverage and implementation notes

The test suite now exercises the previously untested PostgreSQL claim, lease, idempotency,
and dead-letter transaction behavior using the schema shipped with the application. No
changes were needed to those existing database behaviors. The sender gained LOG mode and
local-only simulated failures, with focused unit tests for masking, provider IDs, mode
selection, both failure classifications, and rejecting the failure switch outside the
`local` profile.

## Runners

- Windows: `.github/integration-tests/run-layer1-tests.ps1`
- Unix: `.github/integration-tests/run-layer1-tests.sh`
- Direct command from `shubhstra-reminder-service`:
  `mvn -B -Pintegration-tests test-compile failsafe:integration-test failsafe:verify`

Both runners check Docker availability, execute only Layer 1 integration tests, and print
a pass/fail summary.
