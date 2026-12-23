-- An authenticated socket is not a conversation subscription.
CREATE UNLOGGED TABLE p2_foreground (
  sid uuid PRIMARY KEY, actor uuid NOT NULL, generation uuid NOT NULL UNIQUE,
  expires_at timestamptz NOT NULL, connected timestamptz NOT NULL DEFAULT clock_timestamp(),
  touched timestamptz NOT NULL DEFAULT clock_timestamp()
);
CREATE INDEX p2_foreground_actor ON p2_foreground(actor,connected DESC);
-- NULL while waiting for the recipient's authenticated call.sync.
ALTER TABLE p2_call_route ALTER COLUMN peer_sub DROP NOT NULL;
