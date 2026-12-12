-- Forward-only candidate migration. Apply after g14-current-send.sql.
-- Existing periods stay NULL until an authorized operation initializes them.
DO $$
BEGIN
  IF EXISTS (
    SELECT 1 FROM group_candidate_text_messages m JOIN group_candidate_streams s
      ON s.conversation_id=m.conversation_id WHERE m.server_sequence>s.last_sequence
  ) THEN
    RAISE EXCEPTION 'GROUP allocator is behind stored messages; reconcile before enabling cutoff';
  END IF;
END;
$$;

CREATE TABLE group_candidate_cutoff_audit (
  period_id uuid PRIMARY KEY REFERENCES group_candidate_membership_periods(id),
  audited_last_sequence bigint NOT NULL CHECK (audited_last_sequence >= 0)
);

CREATE OR REPLACE FUNCTION group_candidate_guard_period() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
  committed_sequence bigint;
BEGIN
  IF ROW(NEW.id,NEW.conversation_id,NEW.user_id,NEW.revision,NEW.started_at)
     IS DISTINCT FROM ROW(OLD.id,OLD.conversation_id,OLD.user_id,OLD.revision,OLD.started_at)
     OR (OLD.ended_at IS NOT NULL
         AND ROW(NEW.ended_at,NEW.end_reason) IS DISTINCT FROM ROW(OLD.ended_at,OLD.end_reason))
     OR NEW.visibility_revision<OLD.visibility_revision THEN
    RAISE EXCEPTION 'GROUP membership evidence is immutable or must advance revision' USING ERRCODE='23514';
  END IF;
  IF NEW.first_visible_sequence IS DISTINCT FROM OLD.first_visible_sequence THEN
    IF NEW.visibility_revision<=OLD.visibility_revision OR NEW.first_visible_sequence IS NULL
       OR (OLD.first_visible_sequence IS NOT NULL AND NEW.first_visible_sequence<OLD.first_visible_sequence) THEN
      RAISE EXCEPTION 'GROUP visibility boundary cannot move backwards' USING ERRCODE='23514';
    END IF;
    IF OLD.first_visible_sequence IS NULL THEN
      SELECT last_sequence INTO committed_sequence FROM group_candidate_streams
        WHERE conversation_id=OLD.conversation_id FOR UPDATE;
      IF OLD.ended_at IS NOT NULL OR NEW.ended_at IS NOT NULL OR committed_sequence IS NULL
         OR NEW.first_visible_sequence<>committed_sequence+1 THEN
        RAISE EXCEPTION 'GROUP prospective cutoff requires the locked stream watermark' USING ERRCODE='23514';
      END IF;
      INSERT INTO group_candidate_cutoff_audit(period_id,audited_last_sequence)
        VALUES (OLD.id,committed_sequence);
    END IF;
  END IF;
  RETURN NEW;
END;
$$;
