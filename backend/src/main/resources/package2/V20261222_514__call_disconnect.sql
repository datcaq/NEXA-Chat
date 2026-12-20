ALTER TABLE p2_call_channel ADD COLUMN disconnected_at timestamptz;
ALTER TABLE p2_call_channel ADD COLUMN resumed_call uuid;
