CREATE TABLE p2_identity_codes (
 digest bytea PRIMARY KEY CHECK(octet_length(digest)=32),
 issuer uuid NOT NULL REFERENCES users(id), issued_at timestamptz NOT NULL DEFAULT statement_timestamp(),
 expires_at timestamptz NOT NULL CHECK(expires_at>issued_at), retired_at timestamptz
);
CREATE UNIQUE INDEX p2_identity_current ON p2_identity_codes(issuer) WHERE retired_at IS NULL;
CREATE INDEX p2_identity_expiry ON p2_identity_codes(expires_at);
CREATE FUNCTION p2_identity_retire() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 UPDATE public.p2_identity_codes SET retired_at=clock_timestamp() WHERE issuer=OLD.user_id AND retired_at IS NULL;
 RETURN NULL;
END $$;
CREATE TRIGGER p2_identity_retire AFTER UPDATE OF eligible ON nexa_relationship_candidate.account_eligibility
 FOR EACH ROW WHEN (NOT NEW.eligible) EXECUTE FUNCTION p2_identity_retire();
