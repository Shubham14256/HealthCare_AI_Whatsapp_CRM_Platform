-- Synthetic demo records only. The doctor is not linked to an Auth user until provisioned.
INSERT INTO public.doctors (
    id, auth_user_id, name, phone_number, email, specialization, clinic_name, clinic_address
)
VALUES (
    '00000000-0000-4000-8000-000000000001',
    NULL,
    'Demo Doctor',
    '15555550101',
    'demo.doctor@example.invalid',
    'General Practice',
    'Demo Clinic',
    'Fictional demo location'
)
ON CONFLICT (id) DO NOTHING;

INSERT INTO public.patients (id, doctor_id, phone_number, name, preferred_language)
VALUES (
    '00000000-0000-4000-8000-000000000002',
    '00000000-0000-4000-8000-000000000001',
    '15555550102',
    'Demo Patient',
    'en'
)
ON CONFLICT (id) DO NOTHING;

INSERT INTO public.appointments (
    id, patient_id, doctor_id, appointment_time, status, payment_status, balance_amount
)
VALUES (
    '00000000-0000-4000-8000-000000000003',
    '00000000-0000-4000-8000-000000000002',
    '00000000-0000-4000-8000-000000000001',
    date_trunc('day', now()) + interval '1 day 10 hours',
    'confirmed',
    'pending',
    0.00
)
ON CONFLICT (id) DO NOTHING;
