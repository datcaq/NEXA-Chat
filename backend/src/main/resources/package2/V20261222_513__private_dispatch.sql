CREATE TABLE p2_private_dispatch (
  digest bytea PRIMARY KEY REFERENCES p2_account_challenge(digest) ON DELETE CASCADE ON UPDATE CASCADE,
  sealed bytea NOT NULL CHECK (octet_length(sealed) BETWEEN 32 AND 1024),
  attempts integer NOT NULL DEFAULT 0 CHECK (attempts BETWEEN 0 AND 5),
  available_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
CREATE INDEX p2_private_due ON p2_private_dispatch(available_at) WHERE attempts<5;
