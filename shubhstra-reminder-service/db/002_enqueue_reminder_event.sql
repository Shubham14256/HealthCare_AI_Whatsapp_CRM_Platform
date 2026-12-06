-- A stable idempotency key identifies one logical reminder, not one enqueue attempt.
-- For example, appt:<appointmentId>:reminder reuses the same key on every run for that
-- appointment, while payment:<appointmentId>:<yyyy-mm-dd> permits one payment reminder
-- per appointment per scheduled date. The unique constraint makes concurrent cron runs
-- from separate Node instances converge on the same outbox row instead of duplicating it.
CREATE OR REPLACE FUNCTION public.enqueue_reminder_event(
    p_doctor_id uuid,
    p_patient_id uuid,
    p_appointment_id uuid,
    p_type text,
    p_payload jsonb,
    p_scheduled_at timestamptz,
    p_idempotency_key text
)
RETURNS uuid
LANGUAGE plpgsql
SECURITY INVOKER
AS $function$
DECLARE
    v_event_id uuid;
BEGIN
    IF p_type IS NULL OR p_type NOT IN (
        'APPOINTMENT_REMINDER',
        'PAYMENT_REMINDER',
        'PATIENT_RECALL'
    ) THEN
        RAISE EXCEPTION 'Unsupported reminder type: %', p_type
            USING ERRCODE = '22023';
    END IF;

    INSERT INTO public.reminder_outbox (
        doctor_id,
        patient_id,
        appointment_id,
        type,
        payload,
        next_attempt_at,
        idempotency_key
    )
    VALUES (
        p_doctor_id,
        p_patient_id,
        p_appointment_id,
        p_type,
        COALESCE(p_payload, '{}'::jsonb),
        p_scheduled_at,
        p_idempotency_key
    )
    ON CONFLICT (idempotency_key) DO NOTHING
    RETURNING id INTO v_event_id;

    IF v_event_id IS NULL THEN
        SELECT id
        INTO v_event_id
        FROM public.reminder_outbox
        WHERE idempotency_key = p_idempotency_key;
    END IF;

    RETURN v_event_id;
END;
$function$;

REVOKE ALL ON FUNCTION public.enqueue_reminder_event(
    uuid, uuid, uuid, text, jsonb, timestamptz, text
) FROM PUBLIC;
REVOKE ALL ON FUNCTION public.enqueue_reminder_event(
    uuid, uuid, uuid, text, jsonb, timestamptz, text
) FROM anon, authenticated;
GRANT EXECUTE ON FUNCTION public.enqueue_reminder_event(
    uuid, uuid, uuid, text, jsonb, timestamptz, text
) TO service_role;
