CREATE TABLE nexa_auth_candidate.private_avatars (
  user_id uuid PRIMARY KEY REFERENCES nexa_auth_candidate.accounts(user_id),
  avatar_id uuid NOT NULL UNIQUE,
  content_type text NOT NULL CHECK (content_type IN ('image/jpeg','image/png')),
  width int NOT NULL CHECK (width BETWEEN 1 AND 4096),
  height int NOT NULL CHECK (height BETWEEN 1 AND 4096),
  revision bigint NOT NULL CHECK (revision > 0),
  updated_at timestamptz NOT NULL DEFAULT statement_timestamp(),
  payload bytea NOT NULL CHECK (octet_length(payload) BETWEEN 1 AND 2097152)
);
