ALTER TABLE p2_call_channel ADD COLUMN fresh boolean NOT NULL DEFAULT false;
ALTER TABLE p2_call_route ADD COLUMN pending_actor uuid, ADD COLUMN replay_floor bigint NOT NULL DEFAULT 0;
