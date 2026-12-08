-- Disposable candidate. Use the existing stable membership row as the identity anchor.
-- No GROUP history boundary is inferred for a member created before this schema.
CREATE TABLE group_candidate_membership_periods (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  conversation_id uuid NOT NULL,
  user_id uuid NOT NULL,
  revision bigint NOT NULL CHECK (revision > 0),
  started_at timestamptz NOT NULL,
  ended_at timestamptz,
  end_reason text,
  FOREIGN KEY (conversation_id,user_id) REFERENCES conversation_members(conversation_id,user_id),
  UNIQUE (conversation_id,user_id,revision),
  CHECK ((ended_at IS NULL AND end_reason IS NULL) OR
         (ended_at >= started_at AND end_reason IS NOT NULL AND end_reason IN ('LEFT','REMOVED')))
);
CREATE UNIQUE INDEX group_candidate_one_active_period
  ON group_candidate_membership_periods(conversation_id,user_id) WHERE ended_at IS NULL;

INSERT INTO group_candidate_membership_periods(conversation_id,user_id,revision,started_at)
SELECT member.conversation_id,member.user_id,1,member.joined_at
FROM conversation_members member JOIN conversations room ON room.id=member.conversation_id
WHERE room.type='GROUP' AND member.status='ACTIVE';

CREATE FUNCTION capture_group_candidate_membership_period() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM conversations WHERE id=NEW.conversation_id AND type='GROUP') THEN
    RETURN NEW;
  END IF;
  IF TG_OP='UPDATE' AND OLD.status='ACTIVE' AND NEW.status IN ('LEFT','REMOVED') THEN
    UPDATE group_candidate_membership_periods SET ended_at=greatest(started_at,clock_timestamp()),
      end_reason=NEW.status
      WHERE conversation_id=NEW.conversation_id AND user_id=NEW.user_id AND ended_at IS NULL;
    IF NOT FOUND THEN
      RAISE EXCEPTION 'Missing current GROUP membership period';
    END IF;
  ELSIF NEW.status='ACTIVE' AND (TG_OP='INSERT' OR OLD.status<>'ACTIVE') THEN
    INSERT INTO group_candidate_membership_periods(conversation_id,user_id,revision,started_at)
    SELECT NEW.conversation_id,NEW.user_id,coalesce(max(revision),0)+1,
           greatest(clock_timestamp(),max(ended_at))
    FROM group_candidate_membership_periods
    WHERE conversation_id=NEW.conversation_id AND user_id=NEW.user_id;
  END IF;
  RETURN NEW;
END;
$$;

CREATE TRIGGER group_candidate_capture_membership_period
  AFTER INSERT OR UPDATE OF status ON conversation_members
  FOR EACH ROW EXECUTE FUNCTION capture_group_candidate_membership_period();
