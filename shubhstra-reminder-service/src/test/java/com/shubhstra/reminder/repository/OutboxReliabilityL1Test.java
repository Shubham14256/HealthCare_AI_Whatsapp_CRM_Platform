package com.shubhstra.reminder.repository;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.MountableFile;

import com.shubhstra.reminder.domain.EventStatus;
import com.shubhstra.reminder.domain.ReminderEvent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DataJpaTest(properties = {
        "spring.jpa.hibernate.ddl-auto=none",
        "spring.sql.init.mode=never"
})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(OutboxStateRepository.class)
@Testcontainers
@Tag("integration")
@Tag("Layer1")
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class OutboxReliabilityL1Test {

    private static final UUID DOCTOR_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID PATIENT_ID = UUID.fromString("00000000-0000-4000-8000-000000000002");
    private static final String TRIGGER_NAME = "fail_dead_letter_transition";
    private static final String TRIGGER_FUNCTION = "public.fail_dead_letter_transition()";

    @Container
    private static final PostgreSQLContainer<?> POSTGRES =
            new PostgreSQLContainer<>("postgres:16")
                    .withDatabaseName("shubhstra_test")
                    .withUsername("test")
                    .withPassword("test");

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private OutboxRepository outboxRepository;

    @Autowired
    private OutboxStateRepository outboxStateRepository;

    @DynamicPropertySource
    static void configureDatabase(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("worker.batch-size", () -> "0");
        registry.add("worker.poll-delay-ms", () -> "3600000");
        registry.add("SUPABASE_URL", () -> "https://integration-test.supabase.co");
        registry.add("SUPABASE_JWKS_URL",
                () -> "https://integration-test.supabase.co/auth/v1/.well-known/jwks.json");
    }

    @BeforeAll
    static void initializeSchema() throws Exception {
        POSTGRES.start();
        applyDatabaseScript("000_local_supabase_roles.sql");
        applyDatabaseScript("schema.sql");
        applyDatabaseScript("seed.sql");
    }

    @BeforeEach
    void clearOutboxRowsAndFailureTrigger() {
        jdbcTemplate.execute("DROP TRIGGER IF EXISTS " + TRIGGER_NAME + " ON public.reminder_outbox");
        jdbcTemplate.execute("DROP FUNCTION IF EXISTS " + TRIGGER_FUNCTION);
        jdbcTemplate.execute("TRUNCATE TABLE public.reminder_dead_letter, public.reminder_outbox");
    }

    @Test
    void should_neverReturnSameRowToConcurrentClaims_whenOnlyOneEventIsDue() throws Exception {
        UUID eventId = insertOutbox("PENDING", 0, null, null, "concurrent-claim");
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService workers = Executors.newFixedThreadPool(2);

        try {
            Future<List<ReminderEvent>> firstClaim = workers.submit(
                    () -> claimAfterBarrier("worker-one", ready, start));
            Future<List<ReminderEvent>> secondClaim = workers.submit(
                    () -> claimAfterBarrier("worker-two", ready, start));

            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            List<ReminderEvent> first = firstClaim.get(15, TimeUnit.SECONDS);
            List<ReminderEvent> second = secondClaim.get(15, TimeUnit.SECONDS);

            assertThat(first.size() + second.size()).isEqualTo(1);
            assertThat(Stream.concat(first.stream(), second.stream())
                    .map(ReminderEvent::getId)
                    .toList()).containsExactly(eventId);
            assertThat(first.stream().map(ReminderEvent::getId).toList())
                    .doesNotContainAnyElementsOf(second.stream().map(ReminderEvent::getId).toList());
        } finally {
            start.countDown();
            workers.shutdownNow();
        }
    }

    @Test
    void should_reclaimExpiredLease_whenAnotherWorkerClaimsDueEvents() {
        UUID eventId = insertOutbox(
                "PROCESSING", 1, Instant.now().minusSeconds(60), "worker-one", "expired-lease");

        List<ReminderEvent> claimed = outboxRepository.claimBatch("worker-two", 60, 1);

        assertThat(claimed).hasSize(1);
        assertThat(claimed.get(0).getId()).isEqualTo(eventId);
        assertThat(claimed.get(0).getStatus()).isEqualTo(EventStatus.PROCESSING);
        assertThat(claimed.get(0).getAttempts()).isEqualTo(2);
        assertThat(claimed.get(0).getLockedBy()).isEqualTo("worker-two");
    }

    @Test
    void should_returnExistingEvent_whenEnqueueUsesAnExistingIdempotencyKey() {
        String key = "integration-idempotency-key";
        String enqueueSql = """
                SELECT public.enqueue_reminder_event(
                    CAST(? AS uuid), CAST(? AS uuid), CAST(? AS uuid), CAST(? AS text),
                    CAST(? AS jsonb), CAST(? AS timestamptz), CAST(? AS text)
                )
                """;
        Object[] arguments = {
                DOCTOR_ID,
                PATIENT_ID,
                null,
                "PAYMENT_REMINDER",
                "{}",
                Timestamp.from(Instant.now()),
                key
        };

        UUID firstId = jdbcTemplate.queryForObject(enqueueSql, UUID.class, arguments);
        UUID secondId = jdbcTemplate.queryForObject(enqueueSql, UUID.class, arguments);
        Long rowCount = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM public.reminder_outbox WHERE idempotency_key = ?",
                Long.class,
                key);

        assertThat(firstId).isNotNull();
        assertThat(secondId).isEqualTo(firstId);
        assertThat(rowCount).isEqualTo(1L);
    }

    @Test
    void should_rollbackDeadLetterInsert_whenOutboxDeadTransitionFails() {
        UUID eventId = insertOutbox(
                "PROCESSING", 1, Instant.now().plusSeconds(60), "worker-one", "atomic-dead-letter");
        jdbcTemplate.execute("""
                CREATE FUNCTION public.fail_dead_letter_transition()
                RETURNS trigger
                LANGUAGE plpgsql
                AS $function$
                BEGIN
                    IF NEW.status = 'DEAD' THEN
                        RAISE EXCEPTION 'intentional dead-letter integration test failure';
                    END IF;
                    RETURN NEW;
                END;
                $function$
                """);
        jdbcTemplate.execute("""
                CREATE TRIGGER fail_dead_letter_transition
                BEFORE UPDATE ON public.reminder_outbox
                FOR EACH ROW EXECUTE FUNCTION public.fail_dead_letter_transition()
                """);

        assertThatThrownBy(() ->
                outboxStateRepository.moveToDeadLetter(eventId, "worker-one", "test permanent failure"))
                .isInstanceOf(DataAccessException.class);

        String status = jdbcTemplate.queryForObject(
                "SELECT status FROM public.reminder_outbox WHERE id = ?",
                String.class,
                eventId);
        Long deadLetterCount = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM public.reminder_dead_letter WHERE outbox_id = ?",
                Long.class,
                eventId);

        assertThat(status).isEqualTo("PROCESSING");
        assertThat(deadLetterCount).isEqualTo(0L);
    }

    private static void applyDatabaseScript(String fileName) throws Exception {
        Path modulePath = Path.of("").toAbsolutePath();
        Path script = modulePath.resolve("db").resolve(fileName);
        if (!Files.isRegularFile(script)) {
            throw new IllegalStateException("Could not find database script: " + script);
        }

        String containerPath = "/tmp/" + fileName;
        POSTGRES.copyFileToContainer(MountableFile.forHostPath(script), containerPath);
        var result = POSTGRES.execInContainer(
                "psql",
                "-v",
                "ON_ERROR_STOP=1",
                "-U",
                POSTGRES.getUsername(),
                "-d",
                POSTGRES.getDatabaseName(),
                "-f",
                containerPath);
        if (result.getExitCode() != 0) {
            throw new IllegalStateException("Could not apply " + fileName + ": " + result.getStderr());
        }
    }

    private UUID insertOutbox(
            String status,
            int attempts,
            Instant lockedUntil,
            String lockedBy,
            String idempotencyKey) {
        return jdbcTemplate.queryForObject("""
                INSERT INTO public.reminder_outbox (
                    doctor_id, patient_id, type, status, attempts, max_attempts,
                    locked_until, locked_by, idempotency_key
                )
                VALUES (?, ?, 'PAYMENT_REMINDER', ?, ?, 5, ?, ?, ?)
                RETURNING id
                """,
                UUID.class,
                DOCTOR_ID,
                PATIENT_ID,
                status,
                attempts,
                Timestamp.from(lockedUntil == null ? Instant.now() : lockedUntil),
                lockedBy,
                idempotencyKey);
    }

    private List<ReminderEvent> claimAfterBarrier(
            String workerId,
            CountDownLatch ready,
            CountDownLatch start) throws InterruptedException {
        ready.countDown();
        if (!start.await(10, TimeUnit.SECONDS)) {
            throw new IllegalStateException("Timed out waiting to start concurrent claims");
        }
        return outboxRepository.claimBatch(workerId, 60, 1);
    }
}
