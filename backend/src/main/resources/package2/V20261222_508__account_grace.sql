CREATE TABLE p2_account_grace (
 actor uuid PRIMARY KEY REFERENCES nexa_auth_candidate.accounts(user_id),
 operation uuid NOT NULL,
 state text NOT NULL CHECK(state IN ('PENDING','CANCELLED','FINALIZED')),
 started_at timestamptz NOT NULL,
 due_at timestamptz NOT NULL CHECK(due_at=started_at+interval '720 hours')
);
CREATE INDEX p2_grace_due ON p2_account_grace(due_at) WHERE state='PENDING';

CREATE FUNCTION p2_guard_owner() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  PERFORM user_id FROM nexa_auth_candidate.accounts WHERE user_id=NEW.user_id FOR SHARE;
  IF EXISTS (SELECT 1 FROM public.p2_account_grace WHERE actor=NEW.user_id) THEN
    RAISE EXCEPTION 'Account unavailable' USING ERRCODE='23514';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER p2_guard_owner BEFORE INSERT OR UPDATE OF role,status,user_id ON conversation_members
 FOR EACH ROW WHEN (NEW.role='OWNER' AND NEW.status='ACTIVE') EXECUTE FUNCTION p2_guard_owner();

CREATE FUNCTION p2_guard_account() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF EXISTS (SELECT 1 FROM public.p2_account_grace WHERE actor=NEW.user_id AND state IN ('PENDING','FINALIZED')) THEN
    RAISE EXCEPTION 'Account unavailable' USING ERRCODE='23514';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER p2_guard_account BEFORE UPDATE OF enabled ON nexa_auth_candidate.accounts
 FOR EACH ROW WHEN (NEW.enabled) EXECUTE FUNCTION p2_guard_account();
