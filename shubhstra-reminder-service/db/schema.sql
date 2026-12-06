-- Fresh Supabase schema synthesized from the selected nested database/ SQL scripts.
-- Contradictions resolved:
-- - Identity now links doctors.auth_user_id to auth.users(id); old policies matched doctor IDs
--   or email and are replaced with auth.uid() = doctors.auth_user_id.
-- - RLS-disable experiments are discarded. Every public table below has RLS enabled.
-- - Clinic hours/holidays live in clinic_config; welcome_message lives on doctors.
-- - Patient bot state uses is_bot_paused/bot_paused_at/bot_paused_by, and patient referrals
--   use referred_by; duplicate ai_paused and referred_by_patient_id variants are omitted.
-- - Patient phones are unique within a doctor rather than globally; external-doctor phones
--   are likewise unique per owning doctor. Referral codes remain globally unique.
-- - Appointment payment status values are unified to pending/paid/partial/failed/refunded.
--   Older timestamp-without-time-zone columns are normalized to timestamptz.
-- - Social URLs use the later social_links JSONB representation, not duplicate URL columns.
-- - Repeated migration definitions and embedded real-looking sample credentials/data are omitted.
-- - reminder_outbox status includes SKIPPED for appointment cancellation; clients cannot access
--   either reminder table directly. The service_role uses Supabase's RLS bypass.

BEGIN;

CREATE TABLE IF NOT EXISTS public.doctors (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    auth_user_id uuid UNIQUE REFERENCES auth.users(id) ON DELETE SET NULL,
    name varchar(255) NOT NULL,
    phone_number varchar(20) NOT NULL UNIQUE,
    email varchar(255) NOT NULL UNIQUE,
    specialization varchar(255),
    clinic_name varchar(255),
    clinic_address text,
    consultation_fee numeric(10, 2) DEFAULT 500.00,
    welcome_message text DEFAULT 'Welcome to our clinic! How can we help you today?',
    is_active boolean NOT NULL DEFAULT true,
    whatsapp_phone_number_id varchar(50),
    whatsapp_business_account_id varchar(50),
    whatsapp_access_token text,
    whatsapp_token_expires_at timestamptz,
    display_phone_number varchar(20),
    social_links jsonb NOT NULL DEFAULT '{}'::jsonb,
    subscription_status text NOT NULL DEFAULT 'trial',
    plan_expiry_date timestamptz DEFAULT (now() + interval '7 days'),
    subscription_created_at timestamptz NOT NULL DEFAULT now(),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT doctors_consultation_fee_check
        CHECK (consultation_fee IS NULL OR consultation_fee >= 0),
    CONSTRAINT doctors_subscription_status_check
        CHECK (subscription_status IN ('trial', 'active', 'expired'))
);

COMMENT ON COLUMN public.doctors.whatsapp_access_token IS
    'TODO: encrypt this credential at rest and rotate existing tokens before production use.';

CREATE TABLE IF NOT EXISTS public.external_doctors (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    doctor_id uuid NOT NULL REFERENCES public.doctors(id) ON DELETE CASCADE,
    name varchar(255) NOT NULL,
    phone_number varchar(20) NOT NULL,
    specialization varchar(255),
    commission_percentage numeric(5, 2) NOT NULL DEFAULT 10.00,
    total_commission_due numeric(10, 2) NOT NULL DEFAULT 0.00,
    total_referrals integer NOT NULL DEFAULT 0,
    is_active boolean NOT NULL DEFAULT true,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT external_doctors_owner_phone_unique UNIQUE (doctor_id, phone_number),
    CONSTRAINT external_doctors_id_owner_unique UNIQUE (id, doctor_id),
    CONSTRAINT external_doctors_commission_check
        CHECK (commission_percentage >= 0 AND commission_percentage <= 100),
    CONSTRAINT external_doctors_totals_check
        CHECK (total_commission_due >= 0 AND total_referrals >= 0),
    CONSTRAINT external_doctors_phone_format_check
        CHECK (phone_number ~ '^[0-9]{10,15}$')
);

CREATE TABLE IF NOT EXISTS public.patients (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    doctor_id uuid NOT NULL REFERENCES public.doctors(id) ON DELETE CASCADE,
    phone_number varchar(20) NOT NULL,
    name varchar(255),
    created_at timestamptz NOT NULL DEFAULT now(),
    last_seen_at timestamptz NOT NULL DEFAULT now(),
    email varchar(255),
    notes text,
    is_active boolean NOT NULL DEFAULT true,
    preferred_language varchar(10) NOT NULL DEFAULT 'en',
    referral_code varchar(20) UNIQUE,
    referral_count integer NOT NULL DEFAULT 0,
    referred_by uuid,
    referred_by_doctor_id uuid,
    last_recall_sent timestamptz,
    conversation_state varchar(50) NOT NULL DEFAULT 'idle',
    conversation_data jsonb NOT NULL DEFAULT '{}'::jsonb,
    is_bot_paused boolean NOT NULL DEFAULT false,
    bot_paused_at timestamptz,
    bot_paused_by uuid REFERENCES public.doctors(id) ON DELETE SET NULL,
    CONSTRAINT patients_bot_paused_by_check
        CHECK (bot_paused_by IS NULL OR bot_paused_by = doctor_id),
    CONSTRAINT patients_owner_phone_unique UNIQUE (doctor_id, phone_number),
    CONSTRAINT patients_owner_id_unique UNIQUE (doctor_id, id),
    CONSTRAINT patients_referral_count_check CHECK (referral_count >= 0),
    CONSTRAINT patients_referral_code_check
        CHECK (referral_code IS NULL OR referral_code ~ '^[A-Z0-9]+$'),
    CONSTRAINT patients_referrer_owner_fk
        FOREIGN KEY (doctor_id, referred_by)
        REFERENCES public.patients(doctor_id, id) ON DELETE SET NULL (referred_by),
    CONSTRAINT patients_external_referrer_owner_fk
        FOREIGN KEY (referred_by_doctor_id, doctor_id)
        REFERENCES public.external_doctors(id, doctor_id) ON DELETE SET NULL (referred_by_doctor_id)
);

CREATE TABLE IF NOT EXISTS public.appointments (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    patient_id uuid NOT NULL REFERENCES public.patients(id) ON DELETE CASCADE,
    doctor_id uuid NOT NULL REFERENCES public.doctors(id) ON DELETE CASCADE,
    appointment_time timestamptz NOT NULL,
    status varchar(50) NOT NULL DEFAULT 'pending',
    notes text,
    payment_status varchar(20) NOT NULL DEFAULT 'pending',
    payment_amount numeric(10, 2),
    balance_amount numeric(10, 2) NOT NULL DEFAULT 0.00,
    payment_method varchar(50),
    payment_date timestamptz,
    reminder_sent boolean NOT NULL DEFAULT false,
    queue_number integer,
    consultation_notes text,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT appointments_status_check
        CHECK (status IN ('pending', 'confirmed', 'completed', 'cancelled', 'no_show')),
    CONSTRAINT appointments_payment_status_check
        CHECK (payment_status IN ('pending', 'paid', 'partial', 'failed', 'refunded')),
    CONSTRAINT appointments_amounts_check
        CHECK ((payment_amount IS NULL OR payment_amount >= 0) AND balance_amount >= 0),
    CONSTRAINT appointments_owner_id_unique UNIQUE (doctor_id, id),
    CONSTRAINT appointments_patient_owner_fk
        FOREIGN KEY (doctor_id, patient_id)
        REFERENCES public.patients(doctor_id, id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS public.clinic_config (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    doctor_id uuid NOT NULL UNIQUE REFERENCES public.doctors(id) ON DELETE CASCADE,
    opening_time time NOT NULL DEFAULT '09:00:00',
    closing_time time NOT NULL DEFAULT '18:00:00',
    holidays text[] NOT NULL DEFAULT ARRAY[]::text[],
    calendly_link text,
    review_link text,
    average_consultation_time integer NOT NULL DEFAULT 15,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT clinic_config_hours_check CHECK (opening_time < closing_time),
    CONSTRAINT clinic_config_consultation_time_check CHECK (average_consultation_time > 0)
);

CREATE TABLE IF NOT EXISTS public.queue (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    appointment_id uuid NOT NULL UNIQUE,
    doctor_id uuid NOT NULL REFERENCES public.doctors(id) ON DELETE CASCADE,
    patient_id uuid NOT NULL,
    queue_number integer NOT NULL,
    queue_date date NOT NULL DEFAULT CURRENT_DATE,
    status varchar(50) NOT NULL DEFAULT 'waiting',
    called_at timestamptz,
    completed_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT queue_number_positive_check CHECK (queue_number > 0),
    CONSTRAINT queue_appointment_owner_fk
        FOREIGN KEY (doctor_id, appointment_id)
        REFERENCES public.appointments(doctor_id, id) ON DELETE CASCADE,
    CONSTRAINT queue_patient_owner_fk
        FOREIGN KEY (doctor_id, patient_id)
        REFERENCES public.patients(doctor_id, id) ON DELETE CASCADE,
    CONSTRAINT queue_doctor_date_number_unique UNIQUE (doctor_id, queue_date, queue_number),
    CONSTRAINT queue_status_check
        CHECK (status IN ('waiting', 'called', 'in_consultation', 'completed', 'skipped'))
);

CREATE TABLE IF NOT EXISTS public.messages (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    doctor_id uuid NOT NULL REFERENCES public.doctors(id) ON DELETE CASCADE,
    patient_id uuid,
    phone_number varchar(20) NOT NULL,
    direction varchar(10) NOT NULL,
    message_type varchar(20) NOT NULL DEFAULT 'text',
    message_body text,
    media_url text,
    whatsapp_message_id varchar(255),
    status varchar(20) NOT NULL DEFAULT 'sent',
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT messages_direction_check CHECK (direction IN ('incoming', 'outgoing')),
    CONSTRAINT messages_type_check
        CHECK (message_type IN ('text', 'image', 'document', 'location', 'interactive', 'template')),
    CONSTRAINT messages_status_check CHECK (status IN ('sent', 'delivered', 'read', 'failed')),
    CONSTRAINT messages_patient_owner_fk
        FOREIGN KEY (doctor_id, patient_id)
        REFERENCES public.patients(doctor_id, id) ON DELETE SET NULL (patient_id)
);

CREATE TABLE IF NOT EXISTS public.marketing_campaigns (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    doctor_id uuid NOT NULL REFERENCES public.doctors(id) ON DELETE CASCADE,
    campaign_name varchar(255) NOT NULL,
    message_template text NOT NULL,
    target_audience varchar(50) NOT NULL DEFAULT 'all',
    scheduled_at timestamptz,
    status varchar(50) NOT NULL DEFAULT 'draft',
    sent_count integer NOT NULL DEFAULT 0,
    delivered_count integer NOT NULL DEFAULT 0,
    failed_count integer NOT NULL DEFAULT 0,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT marketing_campaigns_status_check
        CHECK (status IN ('draft', 'scheduled', 'sending', 'completed', 'cancelled')),
    CONSTRAINT marketing_campaigns_audience_check
        CHECK (target_audience IN ('all', 'active', 'inactive', 'new')),
    CONSTRAINT marketing_campaigns_counts_check
        CHECK (sent_count >= 0 AND delivered_count >= 0 AND failed_count >= 0)
);

CREATE TABLE IF NOT EXISTS public.referral_network (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    referring_doctor_id uuid NOT NULL REFERENCES public.doctors(id) ON DELETE CASCADE,
    external_doctor_name varchar(255) NOT NULL,
    external_doctor_phone varchar(20),
    external_doctor_specialization varchar(255),
    commission_percentage numeric(5, 2) NOT NULL DEFAULT 10.00,
    total_referrals integer NOT NULL DEFAULT 0,
    total_commission_due numeric(10, 2) NOT NULL DEFAULT 0.00,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT referral_network_commission_check
        CHECK (commission_percentage >= 0 AND commission_percentage <= 100),
    CONSTRAINT referral_network_totals_check
        CHECK (total_referrals >= 0 AND total_commission_due >= 0)
);

CREATE TABLE IF NOT EXISTS public.doctor_knowledge_base (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    doctor_id uuid NOT NULL REFERENCES public.doctors(id) ON DELETE CASCADE,
    category varchar(50) NOT NULL DEFAULT 'medical',
    symptom_name varchar(255),
    keywords text[],
    medical_advice text,
    question text,
    answer text,
    specialty varchar(100),
    is_active boolean NOT NULL DEFAULT true,
    priority integer NOT NULL DEFAULT 0,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT doctor_knowledge_base_category_check
        CHECK (category IN ('administrative', 'medical')),
    CONSTRAINT doctor_knowledge_base_required_fields_check
        CHECK (
            (category = 'medical' AND symptom_name IS NOT NULL AND keywords IS NOT NULL
                AND medical_advice IS NOT NULL)
            OR
            (category = 'administrative' AND question IS NOT NULL AND answer IS NOT NULL)
        )
);

CREATE TABLE IF NOT EXISTS public.subscriptions (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    doctor_id uuid NOT NULL REFERENCES public.doctors(id) ON DELETE CASCADE,
    plan_name varchar(50) NOT NULL,
    plan_price numeric(10, 2) NOT NULL,
    billing_cycle varchar(20) NOT NULL DEFAULT 'monthly',
    status varchar(50) NOT NULL DEFAULT 'active',
    start_date timestamptz NOT NULL DEFAULT now(),
    end_date timestamptz,
    auto_renew boolean NOT NULL DEFAULT true,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT subscriptions_plan_price_check CHECK (plan_price >= 0),
    CONSTRAINT subscriptions_status_check
        CHECK (status IN ('active', 'cancelled', 'expired', 'trial')),
    CONSTRAINT subscriptions_billing_cycle_check
        CHECK (billing_cycle IN ('monthly', 'quarterly', 'yearly'))
);

CREATE TABLE IF NOT EXISTS public.commission_payments (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    external_doctor_id uuid NOT NULL,
    doctor_id uuid NOT NULL,
    amount numeric(10, 2) NOT NULL,
    payment_date date NOT NULL DEFAULT CURRENT_DATE,
    payment_method varchar(50),
    notes text,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT commission_payments_external_owner_fk
        FOREIGN KEY (external_doctor_id, doctor_id)
        REFERENCES public.external_doctors(id, doctor_id) ON DELETE CASCADE,
    CONSTRAINT commission_payments_amount_check CHECK (amount > 0)
);

CREATE TABLE IF NOT EXISTS public.reminder_outbox (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    doctor_id uuid NOT NULL REFERENCES public.doctors(id) ON DELETE CASCADE,
    patient_id uuid NOT NULL REFERENCES public.patients(id) ON DELETE CASCADE,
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
        CHECK (status IN ('PENDING', 'PROCESSING', 'SENT', 'FAILED', 'DEAD', 'SKIPPED')),
    CONSTRAINT reminder_outbox_type_check
        CHECK (type IN ('APPOINTMENT_REMINDER', 'PAYMENT_REMINDER', 'PATIENT_RECALL')),
    CONSTRAINT reminder_outbox_attempts_check
        CHECK (attempts >= 0 AND max_attempts > 0),
    CONSTRAINT reminder_outbox_id_owner_unique UNIQUE (id, doctor_id),
    CONSTRAINT reminder_outbox_patient_owner_fk
        FOREIGN KEY (doctor_id, patient_id)
        REFERENCES public.patients(doctor_id, id) ON DELETE CASCADE,
    CONSTRAINT reminder_outbox_appointment_owner_fk
        FOREIGN KEY (doctor_id, appointment_id)
        REFERENCES public.appointments(doctor_id, id) ON DELETE SET NULL (appointment_id)
);

CREATE TABLE IF NOT EXISTS public.reminder_dead_letter (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    outbox_id uuid NOT NULL UNIQUE,
    doctor_id uuid NOT NULL REFERENCES public.doctors(id) ON DELETE CASCADE,
    type text NOT NULL,
    payload jsonb NOT NULL,
    attempts integer NOT NULL,
    last_error text,
    moved_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT reminder_dead_letter_type_check
        CHECK (type IN ('APPOINTMENT_REMINDER', 'PAYMENT_REMINDER', 'PATIENT_RECALL')),
    CONSTRAINT reminder_dead_letter_attempts_check CHECK (attempts >= 0),
    CONSTRAINT reminder_dead_letter_outbox_owner_fk
        FOREIGN KEY (outbox_id, doctor_id)
        REFERENCES public.reminder_outbox(id, doctor_id) ON DELETE CASCADE
);

CREATE INDEX IF NOT EXISTS doctors_is_active_idx ON public.doctors (is_active);
CREATE INDEX IF NOT EXISTS doctors_display_phone_number_idx ON public.doctors (display_phone_number);
CREATE INDEX IF NOT EXISTS doctors_whatsapp_phone_number_id_idx ON public.doctors (whatsapp_phone_number_id);
CREATE INDEX IF NOT EXISTS doctors_subscription_status_idx ON public.doctors (subscription_status);
CREATE INDEX IF NOT EXISTS doctors_plan_expiry_date_idx ON public.doctors (plan_expiry_date);
CREATE INDEX IF NOT EXISTS patients_doctor_id_idx ON public.patients (doctor_id);
CREATE INDEX IF NOT EXISTS patients_last_seen_at_idx ON public.patients (last_seen_at);
CREATE INDEX IF NOT EXISTS patients_preferred_language_idx ON public.patients (preferred_language);
CREATE INDEX IF NOT EXISTS patients_referred_by_idx ON public.patients (referred_by);
CREATE INDEX IF NOT EXISTS patients_referred_by_doctor_id_idx ON public.patients (referred_by_doctor_id);
CREATE INDEX IF NOT EXISTS patients_last_recall_sent_idx ON public.patients (last_recall_sent);
CREATE INDEX IF NOT EXISTS patients_conversation_state_idx ON public.patients (conversation_state);
CREATE INDEX IF NOT EXISTS patients_is_bot_paused_idx ON public.patients (is_bot_paused);
CREATE INDEX IF NOT EXISTS appointments_patient_id_idx ON public.appointments (patient_id);
CREATE INDEX IF NOT EXISTS appointments_doctor_id_idx ON public.appointments (doctor_id);
CREATE INDEX IF NOT EXISTS appointments_time_idx ON public.appointments (appointment_time);
CREATE INDEX IF NOT EXISTS appointments_status_idx ON public.appointments (status);
CREATE INDEX IF NOT EXISTS appointments_payment_status_idx ON public.appointments (payment_status);
CREATE INDEX IF NOT EXISTS appointments_reminder_due_idx
    ON public.appointments (appointment_time, reminder_sent) WHERE reminder_sent = false;
CREATE INDEX IF NOT EXISTS appointments_queue_number_idx ON public.appointments (queue_number);
CREATE INDEX IF NOT EXISTS queue_doctor_id_idx ON public.queue (doctor_id);
CREATE INDEX IF NOT EXISTS queue_date_idx ON public.queue (queue_date);
CREATE INDEX IF NOT EXISTS queue_status_idx ON public.queue (status);
CREATE INDEX IF NOT EXISTS queue_number_idx ON public.queue (queue_number);
CREATE INDEX IF NOT EXISTS messages_doctor_id_idx ON public.messages (doctor_id);
CREATE INDEX IF NOT EXISTS messages_patient_id_idx ON public.messages (patient_id);
CREATE INDEX IF NOT EXISTS messages_phone_number_idx ON public.messages (phone_number);
CREATE INDEX IF NOT EXISTS messages_direction_idx ON public.messages (direction);
CREATE INDEX IF NOT EXISTS messages_created_at_idx ON public.messages (created_at DESC);
CREATE INDEX IF NOT EXISTS messages_whatsapp_message_id_idx ON public.messages (whatsapp_message_id);
CREATE INDEX IF NOT EXISTS marketing_campaigns_doctor_id_idx ON public.marketing_campaigns (doctor_id);
CREATE INDEX IF NOT EXISTS marketing_campaigns_status_idx ON public.marketing_campaigns (status);
CREATE INDEX IF NOT EXISTS marketing_campaigns_scheduled_at_idx ON public.marketing_campaigns (scheduled_at);
CREATE INDEX IF NOT EXISTS referral_network_owner_idx ON public.referral_network (referring_doctor_id);
CREATE INDEX IF NOT EXISTS doctor_knowledge_base_owner_idx ON public.doctor_knowledge_base (doctor_id);
CREATE INDEX IF NOT EXISTS doctor_knowledge_base_category_idx ON public.doctor_knowledge_base (category);
CREATE INDEX IF NOT EXISTS doctor_knowledge_base_active_idx ON public.doctor_knowledge_base (is_active);
CREATE INDEX IF NOT EXISTS doctor_knowledge_base_keywords_idx
    ON public.doctor_knowledge_base USING gin (keywords);
CREATE INDEX IF NOT EXISTS subscriptions_doctor_id_idx ON public.subscriptions (doctor_id);
CREATE INDEX IF NOT EXISTS subscriptions_status_idx ON public.subscriptions (status);
CREATE INDEX IF NOT EXISTS subscriptions_end_date_idx ON public.subscriptions (end_date);
CREATE INDEX IF NOT EXISTS external_doctors_owner_idx ON public.external_doctors (doctor_id);
CREATE INDEX IF NOT EXISTS external_doctors_active_idx ON public.external_doctors (is_active);
CREATE INDEX IF NOT EXISTS commission_payments_owner_idx ON public.commission_payments (doctor_id);
CREATE INDEX IF NOT EXISTS commission_payments_date_idx ON public.commission_payments (payment_date);
CREATE INDEX IF NOT EXISTS reminder_outbox_status_next_attempt_idx
    ON public.reminder_outbox (status, next_attempt_at);
CREATE INDEX IF NOT EXISTS reminder_outbox_doctor_created_idx
    ON public.reminder_outbox (doctor_id, created_at DESC);
CREATE INDEX IF NOT EXISTS reminder_outbox_appointment_status_idx
    ON public.reminder_outbox (appointment_id, status);
CREATE INDEX IF NOT EXISTS reminder_dead_letter_doctor_moved_idx
    ON public.reminder_dead_letter (doctor_id, moved_at DESC);

CREATE OR REPLACE FUNCTION public.set_updated_at_column()
RETURNS trigger
LANGUAGE plpgsql
SET search_path = public, pg_temp
AS $function$
BEGIN
    NEW.updated_at := now();
    RETURN NEW;
END;
$function$;

CREATE OR REPLACE FUNCTION public.update_patient_last_seen()
RETURNS trigger
LANGUAGE plpgsql
SET search_path = public, pg_temp
AS $function$
BEGIN
    UPDATE public.patients
    SET last_seen_at = now()
    WHERE id = NEW.patient_id;
    RETURN NEW;
END;
$function$;

CREATE OR REPLACE FUNCTION public.sync_patient_referral_count()
RETURNS trigger
LANGUAGE plpgsql
SET search_path = public, pg_temp
AS $function$
BEGIN
    IF TG_OP = 'UPDATE' THEN
        IF OLD.referred_by IS DISTINCT FROM NEW.referred_by THEN
            UPDATE public.patients
            SET referral_count = GREATEST(referral_count - 1, 0)
            WHERE id = OLD.referred_by;
        END IF;
    END IF;

    IF TG_OP = 'INSERT' THEN
        IF NEW.referred_by IS NOT NULL THEN
            UPDATE public.patients
            SET referral_count = referral_count + 1
            WHERE id = NEW.referred_by;
        END IF;
    ELSIF TG_OP = 'UPDATE' THEN
        IF NEW.referred_by IS NOT NULL AND OLD.referred_by IS DISTINCT FROM NEW.referred_by THEN
            UPDATE public.patients
            SET referral_count = referral_count + 1
            WHERE id = NEW.referred_by;
        END IF;
    END IF;
    RETURN NEW;
END;
$function$;

CREATE OR REPLACE FUNCTION public.sync_external_doctor_referral_count()
RETURNS trigger
LANGUAGE plpgsql
SET search_path = public, pg_temp
AS $function$
BEGIN
    IF TG_OP = 'UPDATE' THEN
        IF (OLD.referred_by_doctor_id, OLD.doctor_id)
           IS DISTINCT FROM (NEW.referred_by_doctor_id, NEW.doctor_id)
           AND OLD.referred_by_doctor_id IS NOT NULL THEN
            UPDATE public.external_doctors
            SET total_referrals = GREATEST(total_referrals - 1, 0),
                updated_at = now()
            WHERE id = OLD.referred_by_doctor_id
              AND doctor_id = OLD.doctor_id;
        END IF;
    END IF;

    IF TG_OP = 'INSERT' THEN
        IF NEW.referred_by_doctor_id IS NOT NULL THEN
            UPDATE public.external_doctors
            SET total_referrals = total_referrals + 1,
                updated_at = now()
            WHERE id = NEW.referred_by_doctor_id
              AND doctor_id = NEW.doctor_id;
        END IF;
    ELSIF TG_OP = 'UPDATE' THEN
        IF NEW.referred_by_doctor_id IS NOT NULL
           AND (OLD.referred_by_doctor_id, OLD.doctor_id)
               IS DISTINCT FROM (NEW.referred_by_doctor_id, NEW.doctor_id) THEN
            UPDATE public.external_doctors
            SET total_referrals = total_referrals + 1,
                updated_at = now()
            WHERE id = NEW.referred_by_doctor_id
              AND doctor_id = NEW.doctor_id;
        END IF;
    END IF;
    RETURN NEW;
END;
$function$;

CREATE OR REPLACE FUNCTION public.generate_referral_code(patient_name text, phone_number text)
RETURNS text
LANGUAGE plpgsql
SECURITY INVOKER
SET search_path = public, pg_temp
AS $function$
DECLARE
    name_part text;
    phone_part text;
    candidate text;
    suffix integer := 0;
BEGIN
    name_part := upper(left(regexp_replace(coalesce(patient_name, ''), '[^a-zA-Z]', '', 'g'), 3));
    IF name_part = '' THEN
        name_part := 'PAT';
    END IF;
    phone_part := right(regexp_replace(coalesce(phone_number, ''), '\D', '', 'g'), 4);
    IF phone_part = '' THEN
        phone_part := '0000';
    END IF;

    candidate := name_part || phone_part;
    WHILE EXISTS (SELECT 1 FROM public.patients WHERE referral_code = candidate) LOOP
        suffix := suffix + 1;
        candidate := name_part || phone_part || suffix::text;
    END LOOP;
    RETURN candidate;
END;
$function$;

CREATE OR REPLACE FUNCTION public.update_expired_subscriptions()
RETURNS void
LANGUAGE plpgsql
SECURITY INVOKER
SET search_path = public, pg_temp
AS $function$
BEGIN
    UPDATE public.doctors
    SET subscription_status = 'expired',
        updated_at = now()
    WHERE plan_expiry_date < now()
      AND subscription_status <> 'expired';
END;
$function$;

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
SET search_path = public, pg_temp
AS $function$
DECLARE
    event_id uuid;
BEGIN
    -- Stable idempotency keys make concurrent cron instances converge on one logical event.
    -- Examples: appt:<appointmentId>:reminder and payment:<appointmentId>:<yyyy-mm-dd>.
    IF p_type IS NULL OR p_type NOT IN (
        'APPOINTMENT_REMINDER', 'PAYMENT_REMINDER', 'PATIENT_RECALL'
    ) THEN
        RAISE EXCEPTION 'Unsupported reminder type: %', p_type USING ERRCODE = '22023';
    END IF;
    IF p_idempotency_key IS NULL OR btrim(p_idempotency_key) = '' THEN
        RAISE EXCEPTION 'Idempotency key is required' USING ERRCODE = '22023';
    END IF;

    INSERT INTO public.reminder_outbox (
        doctor_id, patient_id, appointment_id, type, payload, next_attempt_at, idempotency_key
    )
    VALUES (
        p_doctor_id, p_patient_id, p_appointment_id, p_type,
        coalesce(p_payload, '{}'::jsonb), coalesce(p_scheduled_at, now()), p_idempotency_key
    )
    ON CONFLICT (idempotency_key) DO NOTHING
    RETURNING id INTO event_id;

    IF event_id IS NULL THEN
        SELECT id INTO event_id
        FROM public.reminder_outbox
        WHERE idempotency_key = p_idempotency_key;
    END IF;
    RETURN event_id;
END;
$function$;

CREATE OR REPLACE FUNCTION public.cancel_reminder_events_for_appointment(p_appointment_id uuid)
RETURNS integer
LANGUAGE plpgsql
SECURITY INVOKER
SET search_path = public, pg_temp
AS $function$
DECLARE
    affected_rows integer;
BEGIN
    -- This cancels queued/retryable work. An HTTP send already in flight cannot be recalled.
    UPDATE public.reminder_outbox
    SET status = 'SKIPPED',
        locked_until = NULL,
        locked_by = NULL,
        updated_at = now()
    WHERE appointment_id = p_appointment_id
      AND status IN ('PENDING', 'PROCESSING', 'FAILED');
    GET DIAGNOSTICS affected_rows = ROW_COUNT;
    RETURN affected_rows;
END;
$function$;

DROP TRIGGER IF EXISTS doctors_set_updated_at ON public.doctors;
CREATE TRIGGER doctors_set_updated_at BEFORE UPDATE ON public.doctors
FOR EACH ROW EXECUTE FUNCTION public.set_updated_at_column();

DROP TRIGGER IF EXISTS patients_after_appointment_insert ON public.appointments;
CREATE TRIGGER patients_after_appointment_insert AFTER INSERT ON public.appointments
FOR EACH ROW EXECUTE FUNCTION public.update_patient_last_seen();

DROP TRIGGER IF EXISTS appointments_set_updated_at ON public.appointments;
CREATE TRIGGER appointments_set_updated_at BEFORE UPDATE ON public.appointments
FOR EACH ROW EXECUTE FUNCTION public.set_updated_at_column();

DROP TRIGGER IF EXISTS clinic_config_set_updated_at ON public.clinic_config;
CREATE TRIGGER clinic_config_set_updated_at BEFORE UPDATE ON public.clinic_config
FOR EACH ROW EXECUTE FUNCTION public.set_updated_at_column();

DROP TRIGGER IF EXISTS external_doctors_set_updated_at ON public.external_doctors;
CREATE TRIGGER external_doctors_set_updated_at BEFORE UPDATE ON public.external_doctors
FOR EACH ROW EXECUTE FUNCTION public.set_updated_at_column();

DROP TRIGGER IF EXISTS external_doctor_referral_count ON public.patients;
CREATE TRIGGER external_doctor_referral_count AFTER INSERT OR UPDATE OF referred_by_doctor_id, doctor_id
ON public.patients FOR EACH ROW EXECUTE FUNCTION public.sync_external_doctor_referral_count();

DROP TRIGGER IF EXISTS patient_referral_count ON public.patients;
CREATE TRIGGER patient_referral_count AFTER INSERT OR UPDATE OF referred_by
ON public.patients FOR EACH ROW EXECUTE FUNCTION public.sync_patient_referral_count();

DROP TRIGGER IF EXISTS marketing_campaigns_set_updated_at ON public.marketing_campaigns;
CREATE TRIGGER marketing_campaigns_set_updated_at BEFORE UPDATE ON public.marketing_campaigns
FOR EACH ROW EXECUTE FUNCTION public.set_updated_at_column();

DROP TRIGGER IF EXISTS referral_network_set_updated_at ON public.referral_network;
CREATE TRIGGER referral_network_set_updated_at BEFORE UPDATE ON public.referral_network
FOR EACH ROW EXECUTE FUNCTION public.set_updated_at_column();

DROP TRIGGER IF EXISTS doctor_knowledge_base_set_updated_at ON public.doctor_knowledge_base;
CREATE TRIGGER doctor_knowledge_base_set_updated_at BEFORE UPDATE ON public.doctor_knowledge_base
FOR EACH ROW EXECUTE FUNCTION public.set_updated_at_column();

DROP TRIGGER IF EXISTS subscriptions_set_updated_at ON public.subscriptions;
CREATE TRIGGER subscriptions_set_updated_at BEFORE UPDATE ON public.subscriptions
FOR EACH ROW EXECUTE FUNCTION public.set_updated_at_column();

DROP TRIGGER IF EXISTS reminder_outbox_set_updated_at ON public.reminder_outbox;
CREATE TRIGGER reminder_outbox_set_updated_at BEFORE UPDATE ON public.reminder_outbox
FOR EACH ROW EXECUTE FUNCTION public.set_updated_at_column();

ALTER TABLE public.doctors ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.patients ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.appointments ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.clinic_config ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.queue ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.messages ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.marketing_campaigns ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.referral_network ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.doctor_knowledge_base ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.subscriptions ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.external_doctors ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.commission_payments ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.reminder_outbox ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.reminder_dead_letter ENABLE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS doctors_select_own ON public.doctors;
CREATE POLICY doctors_select_own ON public.doctors
FOR SELECT TO authenticated USING (auth.uid() = auth_user_id);
DROP POLICY IF EXISTS doctors_update_own ON public.doctors;
CREATE POLICY doctors_update_own ON public.doctors
FOR UPDATE TO authenticated USING (auth.uid() = auth_user_id)
WITH CHECK (auth.uid() = auth_user_id);

DROP POLICY IF EXISTS patients_doctor_scope ON public.patients;
CREATE POLICY patients_doctor_scope ON public.patients
FOR ALL TO authenticated
USING (doctor_id IN (SELECT d.id FROM public.doctors AS d WHERE auth.uid() = d.auth_user_id))
WITH CHECK (doctor_id IN (SELECT d.id FROM public.doctors AS d WHERE auth.uid() = d.auth_user_id));

DROP POLICY IF EXISTS appointments_doctor_scope ON public.appointments;
CREATE POLICY appointments_doctor_scope ON public.appointments
FOR ALL TO authenticated
USING (doctor_id IN (SELECT d.id FROM public.doctors AS d WHERE auth.uid() = d.auth_user_id))
WITH CHECK (doctor_id IN (SELECT d.id FROM public.doctors AS d WHERE auth.uid() = d.auth_user_id));

DROP POLICY IF EXISTS clinic_config_doctor_scope ON public.clinic_config;
CREATE POLICY clinic_config_doctor_scope ON public.clinic_config
FOR ALL TO authenticated
USING (doctor_id IN (SELECT d.id FROM public.doctors AS d WHERE auth.uid() = d.auth_user_id))
WITH CHECK (doctor_id IN (SELECT d.id FROM public.doctors AS d WHERE auth.uid() = d.auth_user_id));

DROP POLICY IF EXISTS queue_doctor_scope ON public.queue;
CREATE POLICY queue_doctor_scope ON public.queue
FOR ALL TO authenticated
USING (doctor_id IN (SELECT d.id FROM public.doctors AS d WHERE auth.uid() = d.auth_user_id))
WITH CHECK (doctor_id IN (SELECT d.id FROM public.doctors AS d WHERE auth.uid() = d.auth_user_id));

DROP POLICY IF EXISTS messages_doctor_scope ON public.messages;
CREATE POLICY messages_doctor_scope ON public.messages
FOR ALL TO authenticated
USING (doctor_id IN (SELECT d.id FROM public.doctors AS d WHERE auth.uid() = d.auth_user_id))
WITH CHECK (doctor_id IN (SELECT d.id FROM public.doctors AS d WHERE auth.uid() = d.auth_user_id));

DROP POLICY IF EXISTS marketing_campaigns_doctor_scope ON public.marketing_campaigns;
CREATE POLICY marketing_campaigns_doctor_scope ON public.marketing_campaigns
FOR ALL TO authenticated
USING (doctor_id IN (SELECT d.id FROM public.doctors AS d WHERE auth.uid() = d.auth_user_id))
WITH CHECK (doctor_id IN (SELECT d.id FROM public.doctors AS d WHERE auth.uid() = d.auth_user_id));

DROP POLICY IF EXISTS referral_network_doctor_scope ON public.referral_network;
CREATE POLICY referral_network_doctor_scope ON public.referral_network
FOR ALL TO authenticated
USING (referring_doctor_id IN (
    SELECT d.id FROM public.doctors AS d WHERE auth.uid() = d.auth_user_id
))
WITH CHECK (referring_doctor_id IN (
    SELECT d.id FROM public.doctors AS d WHERE auth.uid() = d.auth_user_id
));

DROP POLICY IF EXISTS knowledge_base_doctor_scope ON public.doctor_knowledge_base;
CREATE POLICY knowledge_base_doctor_scope ON public.doctor_knowledge_base
FOR ALL TO authenticated
USING (doctor_id IN (SELECT d.id FROM public.doctors AS d WHERE auth.uid() = d.auth_user_id))
WITH CHECK (doctor_id IN (SELECT d.id FROM public.doctors AS d WHERE auth.uid() = d.auth_user_id));

DROP POLICY IF EXISTS subscriptions_doctor_read ON public.subscriptions;
CREATE POLICY subscriptions_doctor_read ON public.subscriptions
FOR SELECT TO authenticated
USING (doctor_id IN (SELECT d.id FROM public.doctors AS d WHERE auth.uid() = d.auth_user_id));

DROP POLICY IF EXISTS external_doctors_doctor_scope ON public.external_doctors;
CREATE POLICY external_doctors_doctor_scope ON public.external_doctors
FOR ALL TO authenticated
USING (doctor_id IN (SELECT d.id FROM public.doctors AS d WHERE auth.uid() = d.auth_user_id))
WITH CHECK (doctor_id IN (SELECT d.id FROM public.doctors AS d WHERE auth.uid() = d.auth_user_id));

DROP POLICY IF EXISTS commission_payments_doctor_scope ON public.commission_payments;
CREATE POLICY commission_payments_doctor_scope ON public.commission_payments
FOR ALL TO authenticated
USING (doctor_id IN (SELECT d.id FROM public.doctors AS d WHERE auth.uid() = d.auth_user_id))
WITH CHECK (doctor_id IN (SELECT d.id FROM public.doctors AS d WHERE auth.uid() = d.auth_user_id));

REVOKE ALL ON
    public.doctors, public.external_doctors, public.patients, public.appointments,
    public.clinic_config, public.queue, public.messages, public.marketing_campaigns,
    public.referral_network, public.doctor_knowledge_base, public.subscriptions,
    public.commission_payments, public.reminder_outbox, public.reminder_dead_letter
FROM PUBLIC, anon, authenticated;
GRANT SELECT ON public.doctors TO authenticated;
GRANT UPDATE (
    name, phone_number, specialization, clinic_name, clinic_address, consultation_fee,
    welcome_message, social_links
) ON public.doctors TO authenticated;
GRANT SELECT, INSERT, UPDATE, DELETE ON
    public.patients, public.appointments, public.clinic_config, public.queue,
    public.messages, public.marketing_campaigns, public.referral_network,
    public.doctor_knowledge_base, public.external_doctors, public.commission_payments
TO authenticated;
GRANT SELECT ON public.subscriptions TO authenticated;
GRANT ALL ON public.doctors, public.patients, public.appointments, public.clinic_config,
    public.queue, public.messages, public.marketing_campaigns, public.referral_network,
    public.doctor_knowledge_base, public.subscriptions, public.external_doctors,
    public.commission_payments, public.reminder_outbox, public.reminder_dead_letter
TO service_role;

REVOKE ALL ON FUNCTION public.enqueue_reminder_event(uuid, uuid, uuid, text, jsonb, timestamptz, text)
FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.enqueue_reminder_event(uuid, uuid, uuid, text, jsonb, timestamptz, text)
TO service_role;
REVOKE ALL ON FUNCTION public.cancel_reminder_events_for_appointment(uuid) FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.cancel_reminder_events_for_appointment(uuid) TO service_role;
REVOKE ALL ON FUNCTION public.generate_referral_code(text, text) FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.generate_referral_code(text, text) TO service_role;
REVOKE ALL ON FUNCTION public.update_expired_subscriptions() FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.update_expired_subscriptions() TO service_role;
REVOKE ALL ON FUNCTION public.set_updated_at_column() FROM PUBLIC, anon, authenticated;
REVOKE ALL ON FUNCTION public.update_patient_last_seen() FROM PUBLIC, anon, authenticated;
REVOKE ALL ON FUNCTION public.sync_patient_referral_count() FROM PUBLIC, anon, authenticated;
REVOKE ALL ON FUNCTION public.sync_external_doctor_referral_count() FROM PUBLIC, anon, authenticated;

COMMIT;
