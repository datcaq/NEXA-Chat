CREATE TABLE p2_sfu_admission(
 call_id uuid NOT NULL, actor uuid NOT NULL, identity_id uuid NOT NULL UNIQUE,
 valid_until timestamptz NOT NULL, retry_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 attempts integer NOT NULL DEFAULT 0, done boolean NOT NULL DEFAULT false, last_ok boolean,
 PRIMARY KEY(call_id,actor),
 FOREIGN KEY(call_id,actor) REFERENCES p2_participant(call_id,actor) ON DELETE CASCADE
);
CREATE INDEX p2_sfu_retry ON p2_sfu_admission(retry_at) WHERE NOT done;
