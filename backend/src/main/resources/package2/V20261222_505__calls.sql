CREATE TABLE p2_call (
 id uuid PRIMARY KEY,
 room uuid NOT NULL REFERENCES conversations(id),
 lane text NOT NULL CHECK(lane IN ('DIRECT','GROUP')),
 mode text NOT NULL CHECK(mode IN ('VOICE','VIDEO')),
 initiator uuid NOT NULL REFERENCES users(id),
 state text NOT NULL CHECK(state IN ('RINGING','ACCEPTED','CANCELLED','REJECTED','MISSED','ENDED','FAILED')),
 revision bigint NOT NULL DEFAULT 1 CHECK(revision>0),
 started timestamptz NOT NULL DEFAULT clock_timestamp(),
 deadline timestamptz NOT NULL,
 answered timestamptz,
 ended timestamptz,
 CHECK ((state IN ('RINGING','ACCEPTED'))=(ended IS NULL)),
 CHECK (state<>'ACCEPTED' OR answered IS NOT NULL)
);
CREATE UNIQUE INDEX p2_one_open_per_room ON p2_call(room) WHERE ended IS NULL;
CREATE INDEX p2_call_timeout ON p2_call(deadline) WHERE state='RINGING';
CREATE INDEX p2_call_history ON p2_call(room,started DESC,id DESC);
CREATE TABLE p2_participant (
 call_id uuid NOT NULL REFERENCES p2_call(id),
 actor uuid NOT NULL REFERENCES users(id),
 session_id uuid NOT NULL,
 lineage uuid NOT NULL,
 visibility bigint NOT NULL,
 joined timestamptz NOT NULL DEFAULT clock_timestamp(),
 departed timestamptz,
 PRIMARY KEY(call_id,actor)
);
CREATE INDEX p2_actor_calls ON p2_participant(actor,call_id);
CREATE TABLE p2_call_op (
 actor uuid NOT NULL REFERENCES users(id),
 operation uuid NOT NULL,
 call_id uuid NOT NULL REFERENCES p2_call(id),
 binding uuid NOT NULL,
 session_id uuid NOT NULL,
 visibility bigint NOT NULL,
 action text NOT NULL,
 PRIMARY KEY(actor,operation)
);
CREATE INDEX p2_call_op_call ON p2_call_op(call_id);
