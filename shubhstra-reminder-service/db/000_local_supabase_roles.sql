DO $$
BEGIN
    CREATE ROLE anon NOLOGIN;
EXCEPTION
    WHEN duplicate_object THEN NULL;
END;
$$;

DO $$
BEGIN
    CREATE ROLE authenticated NOLOGIN;
EXCEPTION
    WHEN duplicate_object THEN NULL;
END;
$$;

DO $$
BEGIN
    CREATE ROLE service_role NOLOGIN;
EXCEPTION
    WHEN duplicate_object THEN NULL;
END;
$$;
