CREATE TABLE reminder_outbox (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    doctor_id uuid NOT NULL,
    patient_id uuid NOT NULL,
    appointment_id uuid,
    type text NOT NULL,
    payload jsonb NOT NULL DEFAULT '{}'::jsonb,
    status text NOT NULL DEFAULT 'PENDING',
    attempts integer NOT NULL DEFAULT 0,
    max_attempts integer NOT NULL DEFAULT 5,
    next_attempt_at timestamptz NOT NULL DEFAULT now(),
    locked_until timestamptz,
    locked_by text,
    last_error text,
    provider_message_id text,
    idempotency_key text NOT NULL UNIQUE,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    sent_at timestamptz,
    CONSTRAINT reminder_outbox_status_check
        CHECK (status IN ('PENDING', 'PROCESSING', 'SENT', 'FAILED', 'DEAD')),
    CONSTRAINT reminder_outbox_type_check
        CHECK (type IN ('APPOINTMENT_REMINDER', 'PAYMENT_REMINDER', 'PATIENT_RECALL'))
);

CREATE INDEX reminder_outbox_status_next_attempt_idx
    ON reminder_outbox (status, next_attempt_at);

CREATE INDEX reminder_outbox_doctor_created_idx
    ON reminder_outbox (doctor_id, created_at DESC);

CREATE TABLE reminder_dead_letter (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    outbox_id uuid NOT NULL,
    doctor_id uuid NOT NULL,
    type text NOT NULL,
    payload jsonb NOT NULL,
    attempts integer NOT NULL,
    last_error text,
    moved_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT reminder_dead_letter_type_check
        CHECK (type IN ('APPOINTMENT_REMINDER', 'PAYMENT_REMINDER', 'PATIENT_RECALL'))
);
