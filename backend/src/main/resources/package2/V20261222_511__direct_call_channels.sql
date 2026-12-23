CREATE UNLOGGED TABLE p2_call_channel(
 room uuid NOT NULL, actor uuid NOT NULL, sid uuid NOT NULL, lineage uuid NOT NULL,
 visibility bigint NOT NULL, generation uuid NOT NULL, subscription uuid NOT NULL,
 touched timestamptz NOT NULL DEFAULT clock_timestamp(), PRIMARY KEY(room,actor)
);
CREATE TABLE p2_call_route(
 call_id uuid PRIMARY KEY REFERENCES p2_call(id) ON DELETE CASCADE,
 caller uuid NOT NULL, peer uuid NOT NULL, caller_sid uuid NOT NULL, peer_sid uuid NOT NULL,
 caller_grant uuid NOT NULL, peer_grant uuid NOT NULL, caller_rev bigint NOT NULL, peer_rev bigint NOT NULL,
 caller_gen uuid NOT NULL, peer_gen uuid NOT NULL,
 caller_sub uuid NOT NULL, peer_sub uuid NOT NULL,
 phase integer NOT NULL DEFAULT 0, seq bigint NOT NULL DEFAULT 0,
 caller_lease timestamptz, peer_lease timestamptz
);
CREATE TABLE p2_call_event(
 event_id uuid PRIMARY KEY, call_id uuid NOT NULL REFERENCES p2_call_route ON DELETE CASCADE,
 sender uuid NOT NULL, operation uuid NOT NULL, kind text NOT NULL, seq bigint NOT NULL,
 fingerprint bytea NOT NULL, created timestamptz NOT NULL DEFAULT clock_timestamp(),
 UNIQUE(sender,operation), UNIQUE(call_id,seq)
);
CREATE UNLOGGED TABLE p2_signal_payload(
 event_id uuid PRIMARY KEY REFERENCES p2_call_event ON DELETE CASCADE, payload bytea NOT NULL,
 expires timestamptz NOT NULL DEFAULT clock_timestamp()+interval '60 seconds'
);
CREATE INDEX p2_payload_expiry ON p2_signal_payload(expires);
CREATE INDEX p2_route_peer ON p2_call_route(peer);
CREATE INDEX p2_route_caller ON p2_call_route(caller);
