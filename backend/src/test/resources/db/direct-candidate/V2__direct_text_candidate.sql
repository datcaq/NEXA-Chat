-- Disposable Testcontainers candidate. V2 is test-local; TV3 has not allocated a version.
DO $$
BEGIN
  IF EXISTS (SELECT 1 FROM conversations WHERE type = 'DIRECT') THEN
    RAISE EXCEPTION 'DIRECT candidate requires explicit lineage for existing DIRECT rows';
  END IF;
END;
$$;

CREATE TABLE direct_pairs (
  conversation_id uuid PRIMARY KEY REFERENCES conversations(id),
  account_low uuid NOT NULL REFERENCES users(id),
  account_high uuid NOT NULL REFERENCES users(id),
  last_sequence bigint NOT NULL DEFAULT 0 CHECK (last_sequence >= 0),
  CONSTRAINT direct_canonical_pair CHECK (account_low < account_high),
  CONSTRAINT direct_unique_pair UNIQUE (account_low, account_high),
  CONSTRAINT direct_low_member FOREIGN KEY (conversation_id, account_low)
    REFERENCES conversation_members(conversation_id, user_id) DEFERRABLE INITIALLY DEFERRED,
  CONSTRAINT direct_high_member FOREIGN KEY (conversation_id, account_high)
    REFERENCES conversation_members(conversation_id, user_id) DEFERRABLE INITIALLY DEFERRED
);

-- The two deferred member FKs prove presence at commit. This guard proves the upper bound
-- and requires active MEMBER rows. Existing GROUP member operations follow their V1 rules.
CREATE FUNCTION direct_guard_member() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF EXISTS (SELECT 1 FROM conversations WHERE id = NEW.conversation_id AND type = 'DIRECT')
     AND NOT EXISTS (
       SELECT 1 FROM direct_pairs
       WHERE conversation_id = NEW.conversation_id
         AND NEW.user_id IN (account_low, account_high)
         AND NEW.role = 'MEMBER' AND NEW.status = 'ACTIVE' AND NEW.left_at IS NULL
     ) THEN
    RAISE EXCEPTION 'DIRECT requires its two canonical active members'
      USING ERRCODE = '23514', CONSTRAINT = 'direct_canonical_member';
  END IF;
  RETURN NEW;
END;
$$;

CREATE TRIGGER direct_guard_member
  BEFORE INSERT OR UPDATE ON conversation_members
  FOR EACH ROW EXECUTE FUNCTION direct_guard_member();

CREATE FUNCTION direct_guard_pair() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF TG_OP = 'DELETE' THEN
    RAISE EXCEPTION 'DIRECT pair is retained in the pilot' USING ERRCODE = '23514';
  END IF;
  IF TG_OP = 'UPDATE' THEN
    IF ROW(NEW.conversation_id, NEW.account_low, NEW.account_high)
       IS DISTINCT FROM ROW(OLD.conversation_id, OLD.account_low, OLD.account_high) THEN
      RAISE EXCEPTION 'DIRECT pair identity is immutable' USING ERRCODE = '23514';
    END IF;
  ELSIF NOT EXISTS (SELECT 1 FROM conversations WHERE id = NEW.conversation_id AND type = 'DIRECT') THEN
    RAISE EXCEPTION 'DIRECT pair must reference a DIRECT conversation' USING ERRCODE = '23514';
  END IF;
  RETURN NEW;
END;
$$;

CREATE TRIGGER direct_guard_pair
  BEFORE INSERT OR UPDATE OR DELETE ON direct_pairs
  FOR EACH ROW EXECUTE FUNCTION direct_guard_pair();

CREATE FUNCTION direct_require_pair() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM direct_pairs WHERE conversation_id = NEW.id) THEN
    RAISE EXCEPTION 'DIRECT conversation requires a canonical pair' USING ERRCODE = '23514';
  END IF;
  RETURN NULL;
END;
$$;

CREATE CONSTRAINT TRIGGER direct_require_pair
  AFTER INSERT ON conversations DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.type = 'DIRECT') EXECUTE FUNCTION direct_require_pair();

CREATE FUNCTION direct_guard_conversation_type() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  RAISE EXCEPTION 'DIRECT conversation type is immutable' USING ERRCODE = '23514';
END;
$$;

CREATE TRIGGER direct_guard_conversation_type BEFORE UPDATE OF type ON conversations
  FOR EACH ROW WHEN (OLD.type <> NEW.type AND (OLD.type = 'DIRECT' OR NEW.type = 'DIRECT'))
  EXECUTE FUNCTION direct_guard_conversation_type();

CREATE TABLE direct_text_messages (
  id uuid PRIMARY KEY,
  conversation_id uuid NOT NULL REFERENCES direct_pairs(conversation_id),
  sender_id uuid NOT NULL,
  client_message_id uuid NOT NULL,
  authority_binding uuid NOT NULL,
  payload text NOT NULL CHECK (octet_length(payload) BETWEEN 1 AND 16000),
  created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
  server_sequence bigint NOT NULL CHECK (server_sequence > 0),
  CONSTRAINT direct_sender_member FOREIGN KEY (conversation_id, sender_id)
    REFERENCES conversation_members(conversation_id, user_id),
  CONSTRAINT direct_sender_client_key UNIQUE (sender_id, client_message_id),
  CONSTRAINT direct_conversation_sequence UNIQUE (conversation_id, server_sequence)
);

CREATE FUNCTION direct_retain_text() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  RAISE EXCEPTION 'DIRECT TEXT is insert-only in the pilot' USING ERRCODE = '23514';
END;
$$;

CREATE TRIGGER direct_retain_text BEFORE UPDATE OR DELETE ON direct_text_messages
  FOR EACH ROW EXECUTE FUNCTION direct_retain_text();
