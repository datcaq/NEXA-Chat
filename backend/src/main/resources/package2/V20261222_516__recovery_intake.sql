-- Only disposable account probes enqueue. No plaintext phone or bearer.
CREATE TABLE p2_recovery_intake (
  target bytea PRIMARY KEY CHECK(octet_length(target)=32),
  sealed bytea CHECK(octet_length(sealed) BETWEEN 31 AND 44),
  received timestamptz NOT NULL DEFAULT clock_timestamp()
);
