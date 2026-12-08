-- Disposable GROUP text candidate, applied after membership-periods.sql.
-- V1 and DIRECT storage are unchanged. Unknown legacy visibility stays NULL/denied.
CREATE TABLE group_candidate_streams (
  conversation_id uuid PRIMARY KEY REFERENCES conversations(id),
  last_sequence bigint NOT NULL DEFAULT 0 CHECK (last_sequence >= 0)
);

CREATE FUNCTION group_candidate_guard_stream() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF TG_OP='UPDATE' AND NEW.conversation_id<>OLD.conversation_id THEN
    RAISE EXCEPTION 'GROUP stream identity is immutable' USING ERRCODE='23514';
  END IF;
  IF NOT EXISTS (SELECT 1 FROM conversations WHERE id=NEW.conversation_id AND type='GROUP') THEN
    RAISE EXCEPTION 'GROUP stream requires GROUP conversation' USING ERRCODE='23514';
  END IF;
  RETURN NEW;
END;
$$;
CREATE TRIGGER group_candidate_guard_stream BEFORE INSERT OR UPDATE ON group_candidate_streams
  FOR EACH ROW EXECUTE FUNCTION group_candidate_guard_stream();

INSERT INTO group_candidate_streams(conversation_id) SELECT id FROM conversations WHERE type='GROUP';
CREATE FUNCTION group_candidate_create_stream() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF NEW.type='GROUP' THEN INSERT INTO group_candidate_streams(conversation_id) VALUES (NEW.id); END IF;
  RETURN NEW;
END;
$$;
CREATE TRIGGER group_candidate_create_stream AFTER INSERT ON conversations
  FOR EACH ROW EXECUTE FUNCTION group_candidate_create_stream();

ALTER TABLE group_candidate_membership_periods
  ADD COLUMN first_visible_sequence bigint CHECK (first_visible_sequence > 0),
  ADD COLUMN visibility_revision bigint NOT NULL DEFAULT 1 CHECK (visibility_revision > 0),
  ADD CONSTRAINT group_candidate_period_identity UNIQUE (id,conversation_id,user_id);

CREATE FUNCTION group_candidate_period_boundary() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  -- All application membership/message writers lock conversations first. This lock also
  -- serializes candidate-only fixture writes, without fabricating an earlier history.
  PERFORM id FROM conversations WHERE id=NEW.conversation_id FOR UPDATE;
  SELECT last_sequence + 1 INTO NEW.first_visible_sequence FROM group_candidate_streams
    WHERE conversation_id=NEW.conversation_id FOR UPDATE;
  IF NEW.first_visible_sequence IS NULL THEN
    RAISE EXCEPTION 'GROUP stream unavailable' USING ERRCODE='23514';
  END IF;
  RETURN NEW;
END;
$$;
CREATE TRIGGER group_candidate_period_boundary BEFORE INSERT ON group_candidate_membership_periods
  FOR EACH ROW EXECUTE FUNCTION group_candidate_period_boundary();

CREATE FUNCTION group_candidate_guard_period() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF ROW(NEW.id,NEW.conversation_id,NEW.user_id,NEW.revision,NEW.started_at)
     IS DISTINCT FROM ROW(OLD.id,OLD.conversation_id,OLD.user_id,OLD.revision,OLD.started_at)
     OR (OLD.ended_at IS NOT NULL
         AND ROW(NEW.ended_at,NEW.end_reason) IS DISTINCT FROM ROW(OLD.ended_at,OLD.end_reason))
     OR NEW.visibility_revision<OLD.visibility_revision
     OR (NEW.first_visible_sequence IS DISTINCT FROM OLD.first_visible_sequence
         AND (NEW.visibility_revision<=OLD.visibility_revision
              OR OLD.first_visible_sequence IS NULL
              OR NEW.first_visible_sequence IS NULL
              OR NEW.first_visible_sequence<OLD.first_visible_sequence)) THEN
    RAISE EXCEPTION 'GROUP membership evidence is immutable or must advance revision'
      USING ERRCODE='23514';
  END IF;
  RETURN NEW;
END;
$$;
CREATE TRIGGER group_candidate_guard_period BEFORE UPDATE ON group_candidate_membership_periods
  FOR EACH ROW EXECUTE FUNCTION group_candidate_guard_period();

CREATE TABLE group_candidate_text_messages (
  id uuid PRIMARY KEY,
  conversation_id uuid NOT NULL REFERENCES group_candidate_streams(conversation_id),
  sender_id uuid NOT NULL,
  sender_period_id uuid NOT NULL,
  client_message_id uuid NOT NULL,
  payload text NOT NULL CHECK (octet_length(payload) > 0),
  created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
  server_sequence bigint NOT NULL CHECK (server_sequence > 0),
  FOREIGN KEY (sender_period_id,conversation_id,sender_id)
    REFERENCES group_candidate_membership_periods(id,conversation_id,user_id),
  UNIQUE (conversation_id,sender_id,client_message_id),
  UNIQUE (conversation_id,server_sequence)
);
CREATE FUNCTION group_candidate_retain_message() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  RAISE EXCEPTION 'GROUP TEXT is insert-only in disposable candidate' USING ERRCODE='23514';
END;
$$;
CREATE TRIGGER group_candidate_retain_message BEFORE UPDATE OR DELETE ON group_candidate_text_messages
  FOR EACH ROW EXECUTE FUNCTION group_candidate_retain_message();
