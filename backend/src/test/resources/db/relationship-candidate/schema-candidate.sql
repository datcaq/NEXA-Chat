-- Unversioned TV3 candidate. Apply only to a disposable database after V1, Auth and DIRECT candidates.
CREATE SCHEMA nexa_relationship_candidate;
SET LOCAL search_path = nexa_relationship_candidate, public;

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
  metadata_revision bigint NOT NULL DEFAULT 0 CHECK (metadata_revision >= 0),
  history_revision bigint NOT NULL DEFAULT 0 CHECK (history_revision >= 0),
  UNIQUE (pair_id, actor_is_low)
);

CREATE TABLE direct_authority_grants (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  pair_id uuid NOT NULL REFERENCES relationship_pairs(id),
  actor_is_low boolean NOT NULL,
  conversation_id uuid NOT NULL REFERENCES public.direct_pairs(conversation_id),
  generation bigint NOT NULL CHECK (generation > 0),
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
  retired_replay boolean NOT NULL DEFAULT false,
  CHECK (NOT retired_replay OR original_visible)
);

CREATE FUNCTION guard_grant() RETURNS trigger LANGUAGE plpgsql
SET search_path = nexa_relationship_candidate, public AS $$
BEGIN
  IF TG_OP = 'DELETE' THEN
    RAISE EXCEPTION 'grant history must be retained' USING ERRCODE = '23514';
  ELSIF TG_OP = 'UPDATE' THEN
    IF OLD.lifecycle <> 'ACTIVE' OR NEW.lifecycle <> 'RETIRED'
      OR ROW(OLD.id, OLD.pair_id, OLD.actor_is_low, OLD.conversation_id, OLD.generation, OLD.issued_at)
      IS DISTINCT FROM
      ROW(NEW.id, NEW.pair_id, NEW.actor_is_low, NEW.conversation_id, NEW.generation, NEW.issued_at) THEN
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
  INSERT INTO direct_authority_history(grant_id, lifecycle, policy_revision)
  SELECT NEW.id, NEW.lifecycle, policy_revision FROM relationship_pairs WHERE id = NEW.pair_id;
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
