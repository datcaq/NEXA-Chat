-- Dedicated premium_candidate_history on a fully bootstrapped combined candidate only.
DO $$
BEGIN
  IF to_regclass('public.direct_text_messages') IS NULL
     OR to_regclass('public.group_candidate_text_messages') IS NULL
     OR to_regclass('nexa_relationship_candidate.direct_history_intervals') IS NULL
     OR to_regclass('nexa_auth_candidate.sessions') IS NULL THEN
    RAISE EXCEPTION 'combined candidate prerequisites missing';
  END IF;
END $$;
CREATE TABLE premium_actor_lineage (
  actor_id uuid NOT NULL,
  conversation_type text NOT NULL CHECK (conversation_type IN ('DIRECT','GROUP')),
  conversation_id uuid NOT NULL,
  authority_lineage_id uuid NOT NULL,
  direct_id uuid REFERENCES nexa_relationship_candidate.direct_authority_grants(id),
  period_id uuid,
  PRIMARY KEY (actor_id,conversation_type,conversation_id,authority_lineage_id),
  FOREIGN KEY (conversation_id,actor_id) REFERENCES conversation_members(conversation_id,user_id),
  FOREIGN KEY (period_id,conversation_id,actor_id)
    REFERENCES group_candidate_membership_periods(id,conversation_id,user_id),
  CHECK ((conversation_type='GROUP' AND direct_id IS NULL AND period_id IS NOT NULL
          AND period_id=authority_lineage_id) OR
         (conversation_type='DIRECT' AND period_id IS NULL AND direct_id IS NOT NULL
          AND direct_id=authority_lineage_id))
);

CREATE FUNCTION premium_check_direct() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF NEW.direct_id IS NOT NULL AND NOT EXISTS (
      SELECT 1 FROM nexa_relationship_candidate.direct_authority_grants g
      JOIN nexa_relationship_candidate.relationship_pairs p ON p.id=g.pair_id
      WHERE g.id=NEW.direct_id AND g.conversation_id=NEW.conversation_id
        AND NEW.actor_id=CASE WHEN g.actor_is_low THEN p.account_low ELSE p.account_high END
  ) THEN RAISE EXCEPTION 'invalid lineage' USING ERRCODE='23503'; END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER premium_direct_identity BEFORE INSERT OR UPDATE ON premium_actor_lineage
  FOR EACH ROW EXECUTE FUNCTION premium_check_direct();

CREATE TABLE premium_read_cursor (
  actor_id uuid NOT NULL, conversation_type text NOT NULL, conversation_id uuid NOT NULL,
  authority_lineage_id uuid NOT NULL, visibility_revision bigint NOT NULL,
  read_through_sequence bigint NOT NULL CHECK (read_through_sequence>0),
  through_message_id uuid NOT NULL,
  revision bigint NOT NULL DEFAULT 1 CHECK (revision>0),
  updated_at timestamptz NOT NULL DEFAULT clock_timestamp(),
  PRIMARY KEY (actor_id,conversation_type,conversation_id,authority_lineage_id,visibility_revision),
  FOREIGN KEY (actor_id,conversation_type,conversation_id,authority_lineage_id)
    REFERENCES premium_actor_lineage
);

CREATE TABLE premium_recipient_receipt (
  actor_id uuid NOT NULL, conversation_type text NOT NULL, conversation_id uuid NOT NULL,
  authority_lineage_id uuid NOT NULL, visibility_revision bigint NOT NULL,
  message_id uuid NOT NULL, kind text NOT NULL CHECK (kind IN ('DELIVERED','READ')),
  recorded_at timestamptz NOT NULL DEFAULT clock_timestamp(),
  PRIMARY KEY (actor_id,conversation_type,conversation_id,authority_lineage_id,visibility_revision,message_id,kind),
  FOREIGN KEY (actor_id,conversation_type,conversation_id,authority_lineage_id)
    REFERENCES premium_actor_lineage
);

CREATE TABLE premium_invalidation (
  event_id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  actor_id uuid NOT NULL, conversation_type text NOT NULL, conversation_id uuid NOT NULL,
  authority_lineage_id uuid NOT NULL, visibility_revision bigint NOT NULL,
  kind text NOT NULL CHECK(kind IN ('READ_ADVANCED','SUMMARY_CHANGED')),
  revision bigint NOT NULL CHECK(revision>0),
  FOREIGN KEY (actor_id,conversation_type,conversation_id,authority_lineage_id,visibility_revision)
    REFERENCES premium_read_cursor,
  UNIQUE (actor_id,conversation_type,conversation_id,authority_lineage_id,visibility_revision,kind,revision)
);
