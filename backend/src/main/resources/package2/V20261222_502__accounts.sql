CREATE TABLE p2_account_challenge (
  digest bytea PRIMARY KEY CHECK(octet_length(digest)=32),
  actor uuid NOT NULL REFERENCES nexa_auth_candidate.accounts(user_id),
  purpose text NOT NULL CHECK(purpose IN ('RESET','PHONE')),
  session_id uuid REFERENCES nexa_auth_candidate.sessions(id),
  binding bytea NOT NULL CHECK(octet_length(binding)=32),
  created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
  expires_at timestamptz NOT NULL,
  CHECK((session_id IS NULL) = (purpose='RESET')),
  UNIQUE(actor,purpose)
);
CREATE INDEX p2_account_expiry ON p2_account_challenge(expires_at);
CREATE TABLE p2_deletion_intent (
  actor uuid PRIMARY KEY REFERENCES nexa_auth_candidate.accounts(user_id),
  operation uuid NOT NULL,
  requested_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
