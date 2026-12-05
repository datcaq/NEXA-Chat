\set ON_ERROR_STOP on
BEGIN;
DO $$
BEGIN
  IF current_database() <> 'nexa_day7_android_disposable' THEN
    RAISE EXCEPTION 'Only the named disposable Day 7 database is supported';
  END IF;
END
$$;

\if :{?history}
-- Run after A/B OPEN, before any sends. Share the existing DIRECT pair fence.
SELECT pg_advisory_xact_lock(1314407489, hashtext(p.account_low::text || ':' || p.account_high::text))
FROM nexa_relationship_candidate.relationship_pairs p
JOIN nexa_auth_candidate.accounts lo ON lo.user_id=p.account_low
JOIN nexa_auth_candidate.accounts hi ON hi.user_id=p.account_high
WHERE lo.phone_e164 IN ('+12025550151', '+12025550152')
  AND hi.phone_e164 IN ('+12025550151', '+12025550152');

DO $$
BEGIN
  IF NOT EXISTS (
    SELECT 1 FROM nexa_relationship_candidate.relationship_pairs p
    JOIN public.direct_pairs c USING (account_low,account_high)
    JOIN nexa_auth_candidate.accounts lo ON lo.user_id=p.account_low
    JOIN nexa_auth_candidate.accounts hi ON hi.user_id=p.account_high
    WHERE lo.phone_e164 IN ('+12025550151', '+12025550152')
      AND hi.phone_e164 IN ('+12025550151', '+12025550152')
      AND c.last_sequence=0
  ) THEN
    RAISE EXCEPTION 'Open the fixture A/B DIRECT before the history step and before any SEND';
  END IF;
END
$$;

WITH fixture AS (
  SELECT p.id AS pair_id, c.conversation_id
  FROM nexa_relationship_candidate.relationship_pairs p
  JOIN public.direct_pairs c USING (account_low,account_high)
  JOIN nexa_auth_candidate.accounts lo ON lo.user_id=p.account_low
  JOIN nexa_auth_candidate.accounts hi ON hi.user_id=p.account_high
  WHERE lo.phone_e164 IN ('+12025550151', '+12025550152')
    AND hi.phone_e164 IN ('+12025550151', '+12025550152')
), revisions AS (
  UPDATE nexa_relationship_candidate.direct_disclosure_policies d
  SET history_revision=d.history_revision+1
  FROM fixture f WHERE d.pair_id=f.pair_id AND NOT EXISTS (
    SELECT 1 FROM nexa_relationship_candidate.direct_history_intervals existing
    WHERE existing.pair_id=d.pair_id AND existing.actor_is_low=d.actor_is_low
      AND existing.conversation_id=f.conversation_id AND existing.closed_revision IS NULL
  )
  RETURNING d.pair_id,d.actor_is_low,d.history_revision,f.conversation_id
)
INSERT INTO nexa_relationship_candidate.direct_history_intervals
  (pair_id,actor_is_low,conversation_id,first_sequence,last_sequence,opened_revision)
SELECT pair_id,actor_is_low,conversation_id,1,9223372036854775807,history_revision FROM revisions;

\else
\getenv hash_a NEXA_DAY7_HASH_A
\getenv hash_b NEXA_DAY7_HASH_B
\getenv hash_c NEXA_DAY7_HASH_C

CREATE TEMP TABLE fixture_accounts (
  id uuid DEFAULT gen_random_uuid(), phone text,
  password_hash text CHECK (password_hash ~ '^\{bcrypt\}\$2[aby]\$[0-9]{2}\$[./A-Za-z0-9]{53}$')
) ON COMMIT DROP;
INSERT INTO fixture_accounts(phone,password_hash) VALUES
  ('+12025550151', :'hash_a'), ('+12025550152', :'hash_b'), ('+12025550153', :'hash_c');

DO $$
BEGIN
  IF EXISTS (SELECT 1 FROM nexa_auth_candidate.accounts) THEN
    RAISE EXCEPTION 'Provision only an empty disposable Auth database';
  END IF;
END
$$;

INSERT INTO public.users(id) SELECT id FROM fixture_accounts;
INSERT INTO nexa_auth_candidate.accounts(user_id,phone_e164,password_hash,enabled)
  SELECT id,phone,password_hash,true FROM fixture_accounts;
INSERT INTO nexa_relationship_candidate.account_eligibility(user_id,eligible)
  SELECT id,true FROM fixture_accounts;
INSERT INTO nexa_relationship_candidate.user_discovery_settings(user_id,discoverable)
  SELECT id,true FROM fixture_accounts WHERE phone='+12025550152';

WITH pair AS (
  INSERT INTO nexa_relationship_candidate.relationship_pairs(account_low,account_high)
  SELECT least(a.id,b.id),greatest(a.id,b.id) FROM fixture_accounts a,fixture_accounts b
  WHERE a.phone='+12025550151' AND b.phone='+12025550152'
  RETURNING id
)
INSERT INTO nexa_relationship_candidate.direct_disclosure_policies
  (pair_id,actor_is_low,open_permit,metadata_visible,history_visible,requested_scope_visible,fresh_original_permit,
   metadata_revision,history_revision)
SELECT id,low,true,true,true,true,true,1,1 FROM pair CROSS JOIN (VALUES(true),(false)) side(low);
\endif
COMMIT;
