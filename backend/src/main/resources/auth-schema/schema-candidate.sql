-- Disposable AUTH-D4-R2 candidate. Apply explicitly after baseline V1 on a disposable DB.
-- This file is outside Flyway's migration locations and has no official version.
CREATE SCHEMA nexa_auth_candidate;

CREATE TABLE nexa_auth_candidate.accounts (
  user_id uuid PRIMARY KEY REFERENCES public.users(id),
  phone_e164 varchar(16) NOT NULL UNIQUE CHECK (phone_e164 ~ '^[+][1-9][0-9]{1,14}$'),
  password_hash text NOT NULL CHECK (length(password_hash) > 0),
  enabled boolean NOT NULL DEFAULT false,
  display_name text,
  bio text,
  avatar_url text,
  profile_complete boolean NOT NULL DEFAULT false,
  profile_version bigint NOT NULL DEFAULT 0 CHECK (profile_version >= 0)
);

-- One refresh family per server session. All generations lock this same row.
CREATE TABLE nexa_auth_candidate.sessions (
  id uuid PRIMARY KEY,
  user_id uuid NOT NULL REFERENCES nexa_auth_candidate.accounts(user_id),
  created_at timestamptz NOT NULL,
  absolute_expires_at timestamptz NOT NULL,
  revoked_at timestamptz,
  CHECK (absolute_expires_at > created_at),
  CHECK (absolute_expires_at <= created_at + interval '720 hours')
);

CREATE TABLE nexa_auth_candidate.refresh_credentials (
  token_hash char(64) PRIMARY KEY CHECK (token_hash ~ '^[0-9a-f]{64}$'),
  session_id uuid NOT NULL REFERENCES nexa_auth_candidate.sessions(id) ON DELETE CASCADE,
  generation bigint NOT NULL CHECK (generation >= 0),
  consumed_at timestamptz,
  UNIQUE (session_id, generation)
);
CREATE UNIQUE INDEX one_current_refresh_per_session
  ON nexa_auth_candidate.refresh_credentials(session_id) WHERE consumed_at IS NULL;
-- Retain hash rows in revoked families until absolute expiry for bounded logout idempotency.
