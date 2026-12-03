-- Unversioned TV3 candidate. Apply only to a disposable database after V1, Auth and DIRECT candidates.
CREATE SCHEMA nexa_relationship_candidate;
SET LOCAL search_path = nexa_relationship_candidate, public;

-- This row is the cross-process account eligibility fence. Missing rows deny.
CREATE TABLE account_eligibility (
  user_id uuid PRIMARY KEY REFERENCES nexa_auth_candidate.accounts(user_id),
  eligible boolean NOT NULL,
  revision bigint NOT NULL DEFAULT 0 CHECK (revision >= 0)
);

-- Auth takes its account row before this trigger touches eligibility. DIRECT
-- takes its actor's Auth fence before locking eligibility for either participant.
CREATE FUNCTION advance_auth_eligibility_epoch() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  UPDATE nexa_relationship_candidate.account_eligibility
     SET revision=revision+1 WHERE user_id=NEW.user_id;
  RETURN NEW;
END;
$$;
CREATE TRIGGER advance_auth_eligibility_epoch
  AFTER UPDATE OF enabled ON nexa_auth_candidate.accounts
  FOR EACH ROW WHEN (OLD.enabled IS DISTINCT FROM NEW.enabled)
  EXECUTE FUNCTION advance_auth_eligibility_epoch();

CREATE TABLE relationship_pairs (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  account_low uuid NOT NULL REFERENCES nexa_auth_candidate.accounts(user_id),
  account_high uuid NOT NULL REFERENCES nexa_auth_candidate.accounts(user_id),
  low_eligible boolean NOT NULL DEFAULT true,
  high_eligible boolean NOT NULL DEFAULT true,
  policy_revision bigint NOT NULL DEFAULT 0 CHECK (policy_revision >= 0),
  UNIQUE (account_low, account_high),
  CHECK (account_low < account_high)
);
CREATE INDEX relationship_pairs_high ON relationship_pairs(account_high, account_low);

CREATE TABLE friend_requests (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  pair_id uuid NOT NULL REFERENCES relationship_pairs(id),
  requester_is_low boolean NOT NULL,
  status text NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING','ACCEPTED','REJECTED','CANCELLED')),
  created_at timestamptz NOT NULL DEFAULT statement_timestamp(),
  resolved_at timestamptz,
  CHECK ((status = 'PENDING') = (resolved_at IS NULL))
);
CREATE UNIQUE INDEX one_pending_friend_request ON friend_requests(pair_id) WHERE status = 'PENDING';

CREATE TABLE friendships (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  pair_id uuid NOT NULL UNIQUE REFERENCES relationship_pairs(id),
  active boolean NOT NULL
);
CREATE TABLE direct_consents (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  pair_id uuid NOT NULL REFERENCES relationship_pairs(id),
  actor_is_low boolean NOT NULL,
  UNIQUE (pair_id, actor_is_low)
);
CREATE TABLE user_blocks (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  pair_id uuid NOT NULL REFERENCES relationship_pairs(id),
  actor_is_low boolean NOT NULL,
  UNIQUE (pair_id, actor_is_low)
);
CREATE TABLE user_discovery_settings (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id uuid NOT NULL UNIQUE REFERENCES nexa_auth_candidate.accounts(user_id),
  discoverable boolean NOT NULL DEFAULT false
);
CREATE TABLE direct_disclosure_policies (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  pair_id uuid NOT NULL REFERENCES relationship_pairs(id),
  actor_is_low boolean NOT NULL,
  open_permit boolean NOT NULL DEFAULT false,
  metadata_visible boolean NOT NULL DEFAULT false,
  history_visible boolean NOT NULL DEFAULT false,
  requested_scope_visible boolean NOT NULL DEFAULT false,
  fresh_original_permit boolean NOT NULL DEFAULT false,
  metadata_revision bigint NOT NULL DEFAULT 0 CHECK (metadata_revision >= 0),
  history_revision bigint NOT NULL DEFAULT 0 CHECK (history_revision >= 0),
  UNIQUE (pair_id, actor_is_low)
);

CREATE TABLE direct_history_intervals (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  pair_id uuid NOT NULL,
  actor_is_low boolean NOT NULL,
  conversation_id uuid NOT NULL REFERENCES public.direct_pairs(conversation_id),
  first_sequence bigint NOT NULL CHECK (first_sequence > 0),
  last_sequence bigint NOT NULL CHECK (last_sequence >= first_sequence),
  opened_revision bigint NOT NULL CHECK (opened_revision > 0),
  closed_revision bigint CHECK (closed_revision > opened_revision),
  opened_at timestamptz NOT NULL DEFAULT statement_timestamp(),
  closed_at timestamptz,
  FOREIGN KEY (pair_id, actor_is_low) REFERENCES direct_disclosure_policies(pair_id, actor_is_low),
  CHECK ((closed_revision IS NULL) = (closed_at IS NULL)),
  CHECK (closed_at IS NULL OR closed_at >= opened_at)
);
CREATE UNIQUE INDEX direct_current_interval_start
  ON direct_history_intervals(pair_id, actor_is_low, first_sequence) WHERE closed_revision IS NULL;

CREATE TABLE direct_authority_grants (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  pair_id uuid NOT NULL REFERENCES relationship_pairs(id),
  actor_is_low boolean NOT NULL,
  conversation_id uuid NOT NULL REFERENCES public.direct_pairs(conversation_id),
  generation bigint NOT NULL CHECK (generation > 0),
  low_eligibility_revision bigint NOT NULL CHECK (low_eligibility_revision >= 0),
  high_eligibility_revision bigint NOT NULL CHECK (high_eligibility_revision >= 0),
  lifecycle text NOT NULL DEFAULT 'ACTIVE' CHECK (lifecycle IN ('ACTIVE','RETIRED')),
  issued_at timestamptz NOT NULL DEFAULT statement_timestamp(),
  retired_at timestamptz,
  UNIQUE (pair_id, actor_is_low, generation),
  CHECK ((lifecycle = 'RETIRED') = (retired_at IS NOT NULL)),
  CHECK (retired_at IS NULL OR retired_at >= issued_at)
);
CREATE UNIQUE INDEX one_active_direct_grant ON direct_authority_grants(pair_id, actor_is_low)
  WHERE lifecycle = 'ACTIVE';

CREATE TABLE direct_authority_history (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  grant_id uuid NOT NULL REFERENCES direct_authority_grants(id),
  lifecycle text NOT NULL CHECK (lifecycle IN ('ACTIVE','RETIRED')),
  policy_revision bigint NOT NULL CHECK (policy_revision >= 0),
  recorded_at timestamptz NOT NULL DEFAULT statement_timestamp(),
  UNIQUE (grant_id, lifecycle)
);

CREATE TABLE direct_operation_disclosures (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  message_id uuid NOT NULL UNIQUE REFERENCES public.direct_text_messages(id),
  grant_id uuid NOT NULL REFERENCES direct_authority_grants(id),
  original_visible boolean NOT NULL DEFAULT false,
  -- Historical evidence only. The current persistent Reader never admits retired replay.
  retired_replay boolean NOT NULL DEFAULT false,
  authorized_revision bigint CHECK (authorized_revision >= 0),
  recorded_at timestamptz NOT NULL DEFAULT statement_timestamp(),
  CHECK (NOT retired_replay OR original_visible)
);

CREATE FUNCTION guard_grant() RETURNS trigger LANGUAGE plpgsql
SET search_path = nexa_relationship_candidate, public AS $$
BEGIN
  IF TG_OP = 'DELETE' THEN
    RAISE EXCEPTION 'grant history must be retained' USING ERRCODE = '23514';
  ELSIF TG_OP = 'UPDATE' THEN
    IF OLD.lifecycle <> 'ACTIVE' OR NEW.lifecycle <> 'RETIRED'
      OR ROW(OLD.id, OLD.pair_id, OLD.actor_is_low, OLD.conversation_id, OLD.generation, OLD.issued_at,
             OLD.low_eligibility_revision, OLD.high_eligibility_revision)
      IS DISTINCT FROM
      ROW(NEW.id, NEW.pair_id, NEW.actor_is_low, NEW.conversation_id, NEW.generation, NEW.issued_at,
             NEW.low_eligibility_revision, NEW.high_eligibility_revision) THEN
      RAISE EXCEPTION 'only ACTIVE to RETIRED is allowed' USING ERRCODE = '23514';
    END IF;
  ELSIF NEW.lifecycle <> 'ACTIVE' OR NOT EXISTS (
      SELECT 1 FROM relationship_pairs r
      JOIN public.direct_pairs d USING (account_low, account_high)
      WHERE r.id = NEW.pair_id AND d.conversation_id = NEW.conversation_id
  ) THEN
    RAISE EXCEPTION 'grant must start active on its canonical conversation' USING ERRCODE = '23514';
  END IF;
  RETURN NEW;
END;
$$;

CREATE FUNCTION record_grant_history() RETURNS trigger LANGUAGE plpgsql
SET search_path = nexa_relationship_candidate, public AS $$
BEGIN
  INSERT INTO direct_authority_history(grant_id, lifecycle, policy_revision, recorded_at)
  SELECT NEW.id, NEW.lifecycle, policy_revision, coalesce(NEW.retired_at, NEW.issued_at)
    FROM relationship_pairs WHERE id = NEW.pair_id;
  RETURN NEW;
END;
$$;

CREATE FUNCTION reject_grant_history_mutation() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  RAISE EXCEPTION 'grant history is append-only' USING ERRCODE = '23514';
END;
$$;
CREATE TRIGGER guard_grant BEFORE INSERT OR UPDATE OR DELETE ON direct_authority_grants
  FOR EACH ROW EXECUTE FUNCTION guard_grant();
CREATE TRIGGER record_grant_history AFTER INSERT OR UPDATE ON direct_authority_grants
  FOR EACH ROW EXECUTE FUNCTION record_grant_history();
CREATE TRIGGER immutable_grant_history BEFORE UPDATE OR DELETE ON direct_authority_history
  FOR EACH ROW EXECUTE FUNCTION reject_grant_history_mutation();
CREATE TRIGGER preserve_grant_history BEFORE TRUNCATE ON direct_authority_history
  FOR EACH STATEMENT EXECUTE FUNCTION reject_grant_history_mutation();


CREATE FUNCTION guard_history_interval() RETURNS trigger LANGUAGE plpgsql
SET search_path = nexa_relationship_candidate, public AS $$
BEGIN
  IF TG_OP = 'DELETE' OR TG_OP = 'TRUNCATE' THEN
    RAISE EXCEPTION 'history intervals must be retained' USING ERRCODE = '23514';
  ELSIF TG_OP = 'UPDATE' THEN
    IF OLD.closed_revision IS NOT NULL OR NEW.closed_revision IS NULL OR
       ROW(OLD.id, OLD.pair_id, OLD.actor_is_low, OLD.conversation_id,
           OLD.first_sequence, OLD.last_sequence, OLD.opened_revision, OLD.opened_at)
       IS DISTINCT FROM
       ROW(NEW.id, NEW.pair_id, NEW.actor_is_low, NEW.conversation_id,
           NEW.first_sequence, NEW.last_sequence, NEW.opened_revision, NEW.opened_at) THEN
      RAISE EXCEPTION 'only interval retirement is allowed' USING ERRCODE = '23514';
    END IF;
  ELSE
    PERFORM pg_advisory_xact_lock(1314407489, hashtext(r.account_low || ':' || r.account_high))
      FROM relationship_pairs r JOIN public.direct_pairs c USING (account_low, account_high)
     WHERE r.id = NEW.pair_id AND c.conversation_id = NEW.conversation_id;
    IF NOT FOUND OR NEW.closed_revision IS NOT NULL OR EXISTS (
        SELECT 1 FROM direct_history_intervals i
         WHERE i.pair_id=NEW.pair_id AND i.actor_is_low=NEW.actor_is_low AND i.closed_revision IS NULL
           AND i.first_sequence <= NEW.last_sequence AND i.last_sequence >= NEW.first_sequence
    ) THEN
      RAISE EXCEPTION 'expected a new nonoverlapping interval on its canonical conversation'
        USING ERRCODE = '23514';
    END IF;
  END IF;
  RETURN NEW;
END;
$$;
CREATE TRIGGER guard_history_interval BEFORE INSERT OR UPDATE OR DELETE ON direct_history_intervals
  FOR EACH ROW EXECUTE FUNCTION guard_history_interval();
CREATE TRIGGER preserve_history_intervals BEFORE TRUNCATE ON direct_history_intervals
  FOR EACH STATEMENT EXECUTE FUNCTION guard_history_interval();
