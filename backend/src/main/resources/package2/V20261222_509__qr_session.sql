-- A legacy code cannot prove its issuing session. Retire without deleting history.
ALTER TABLE p2_identity_codes ADD COLUMN issuing_session uuid;
UPDATE p2_identity_codes SET retired_at=clock_timestamp() WHERE retired_at IS NULL;
ALTER TABLE p2_identity_codes ADD CONSTRAINT p2_identity_session_required
    CHECK (retired_at IS NOT NULL OR issuing_session IS NOT NULL);
CREATE INDEX p2_code_session ON p2_identity_codes(issuing_session) WHERE retired_at IS NULL;
CREATE FUNCTION p2_retire_session_codes() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 UPDATE public.p2_identity_codes SET retired_at=clock_timestamp()
 WHERE issuing_session=NEW.id AND issuer=NEW.user_id AND retired_at IS NULL;
 RETURN NULL;
END $$;
CREATE TRIGGER p2_code_logout AFTER UPDATE OF revoked_at ON nexa_auth_candidate.sessions
 FOR EACH ROW WHEN (NEW.revoked_at IS NOT NULL) EXECUTE FUNCTION p2_retire_session_codes();
