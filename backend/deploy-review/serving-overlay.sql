-- Serving overlay only. Apply under migration role with ON_ERROR_STOP.
BEGIN;
SET LOCAL lock_timeout='3s';
SELECT pg_advisory_xact_lock(734602181);
DO $$ BEGIN
 IF to_regclass('public.premium_read_cursor') IS NULL OR to_regclass('public.group_candidate_membership_periods') IS NULL
    OR to_regclass('public.direct_text_messages') IS NULL THEN
   RAISE EXCEPTION 'Unsupported serving lineage';
 END IF;
END $$;
CREATE TABLE IF NOT EXISTS public.serving_rate(
 subject bytea NOT NULL CHECK(octet_length(subject)=32),action text NOT NULL,
 bucket bigint NOT NULL,hits integer NOT NULL CHECK(hits>0),PRIMARY KEY(subject,action));
CREATE INDEX IF NOT EXISTS serving_rate_expiry ON public.serving_rate(bucket);
CREATE TABLE IF NOT EXISTS public.serving_revision(version integer PRIMARY KEY CHECK(version=1));
INSERT INTO public.serving_revision VALUES(1) ON CONFLICT DO NOTHING;
SELECT subject,action,bucket,hits FROM public.serving_rate LIMIT 0;
COMMIT;
