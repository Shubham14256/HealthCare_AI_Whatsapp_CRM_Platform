# Database setup

1. Run `schema.sql` once in a fresh Supabase project's SQL Editor.
2. Optionally run `seed.sql` for one fictional doctor, patient, and appointment.
3. Link the demo doctor to a real Auth user only through a trusted admin workflow.
4. `service_role` bypasses RLS; never expose its key to a browser.
5. Reminder tables are inaccessible to `anon` and `authenticated`; use the service role and RPCs.
6. `doctors.whatsapp_access_token` still needs encryption at rest before production.
7. Reminder cancellation is best-effort if a provider HTTP send is already in flight.
8. Use a Supabase direct/session connection for the Java worker, not transaction pooling.
