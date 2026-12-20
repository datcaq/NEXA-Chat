CREATE TABLE p2_group_closures (
 conversation_id uuid PRIMARY KEY REFERENCES conversations(id),
 actor_id uuid NOT NULL REFERENCES users(id),
 period_id uuid NOT NULL REFERENCES group_candidate_membership_periods(id),
 operation_id uuid NOT NULL,
 closed_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 UNIQUE(actor_id,operation_id)
);
CREATE FUNCTION p2_guard_closed_group() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF EXISTS(SELECT 1 FROM public.p2_group_closures WHERE conversation_id=NEW.conversation_id)
 THEN RAISE EXCEPTION 'group closed' USING ERRCODE='23514'; END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER p2_no_rejoin BEFORE INSERT OR UPDATE OF status ON conversation_members
 FOR EACH ROW WHEN (NEW.status='ACTIVE') EXECUTE FUNCTION p2_guard_closed_group();
CREATE TRIGGER p2_no_reinvite BEFORE INSERT OR UPDATE OF status ON group_invitations
 FOR EACH ROW WHEN (NEW.status='PENDING') EXECUTE FUNCTION p2_guard_closed_group();
