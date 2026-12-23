ALTER TABLE nexa_relationship_candidate.user_discovery_settings
  ADD COLUMN version bigint NOT NULL DEFAULT 0 CHECK (version >= 0),
  ADD COLUMN updated_at timestamptz NOT NULL DEFAULT statement_timestamp();

INSERT INTO nexa_relationship_candidate.user_discovery_settings(user_id,discoverable)
SELECT user_id,false FROM nexa_auth_candidate.accounts
ON CONFLICT (user_id) DO NOTHING;
