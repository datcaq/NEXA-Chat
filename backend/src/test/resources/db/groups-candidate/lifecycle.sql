-- Forward-only disposable migration. Existing GROUP boundaries are deliberately left untouched.
DO $$
BEGIN
  IF EXISTS (
    SELECT 1 FROM conversations c
    WHERE c.type='GROUP' AND (SELECT count(*) FROM conversation_members m
      WHERE m.conversation_id=c.id AND m.role='OWNER' AND m.status='ACTIVE') <> 1
  ) THEN
    RAISE EXCEPTION 'Resolve groups with an invalid active owner count before migration';
  END IF;
END;
$$;

CREATE TABLE group_candidate_owner_transfers (
  conversation_id uuid NOT NULL REFERENCES conversations(id),
  actor_id uuid NOT NULL,
  operation_id uuid NOT NULL,
  actor_period uuid NOT NULL,
  target_id uuid NOT NULL,
  target_period uuid NOT NULL,
  PRIMARY KEY (conversation_id, actor_id, operation_id),
  CHECK (actor_id <> target_id),
  FOREIGN KEY (actor_period, conversation_id, actor_id)
    REFERENCES group_candidate_membership_periods(id, conversation_id, user_id),
  FOREIGN KEY (target_period, conversation_id, target_id)
    REFERENCES group_candidate_membership_periods(id, conversation_id, user_id)
);

CREATE FUNCTION group_candidate_check_owner(group_id uuid) RETURNS void LANGUAGE plpgsql AS $$
BEGIN
  PERFORM id FROM conversations WHERE id=group_id AND type='GROUP' FOR UPDATE;
  IF FOUND AND (SELECT count(*) FROM conversation_members
      WHERE conversation_id=group_id AND role='OWNER' AND status='ACTIVE') <> 1 THEN
    RAISE EXCEPTION 'A group requires one active owner' USING ERRCODE='23514';
  END IF;
END;
$$;

CREATE FUNCTION group_candidate_membership_owner_trigger() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF TG_OP <> 'DELETE' THEN
    PERFORM group_candidate_check_owner(NEW.conversation_id);
  END IF;
  IF TG_OP = 'DELETE' OR (TG_OP = 'UPDATE' AND OLD.conversation_id <> NEW.conversation_id) THEN
    PERFORM group_candidate_check_owner(OLD.conversation_id);
  END IF;
  RETURN NULL;
END;
$$;

CREATE FUNCTION group_candidate_conversation_owner_trigger() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  PERFORM group_candidate_check_owner(NEW.id);
  RETURN NULL;
END;
$$;

CREATE CONSTRAINT TRIGGER group_candidate_check_member_owner
AFTER INSERT OR UPDATE OR DELETE ON conversation_members DEFERRABLE INITIALLY DEFERRED
FOR EACH ROW EXECUTE FUNCTION group_candidate_membership_owner_trigger();

CREATE CONSTRAINT TRIGGER group_candidate_check_conversation_owner
AFTER INSERT OR UPDATE OF type ON conversations DEFERRABLE INITIALLY DEFERRED
FOR EACH ROW EXECUTE FUNCTION group_candidate_conversation_owner_trigger();
