-- Disposable DIRECT Media R1 schema. Apply only after shared V1 and DIRECT candidate V2.
CREATE UNIQUE INDEX media_candidate_direct_link
  ON direct_text_messages(id, conversation_id, sender_id, authority_binding);

CREATE TABLE media_candidate_uploads (
  id uuid PRIMARY KEY,
  conversation_id uuid NOT NULL REFERENCES direct_pairs(conversation_id),
  owner_id uuid NOT NULL,
  operation_id uuid NOT NULL,
  grant_id uuid NOT NULL,
  grant_generation bigint NOT NULL CHECK (grant_generation > 0),
  original_file_name text NOT NULL CHECK (octet_length(original_file_name) BETWEEN 1 AND 255),
  mime_type text NOT NULL,
  media_type text NOT NULL,
  size_bytes bigint NOT NULL CHECK (
    (media_type = 'IMAGE' AND mime_type IN ('image/png','image/jpeg') AND size_bytes BETWEEN 1 AND 8388608)
    OR (media_type = 'FILE' AND mime_type = 'application/pdf' AND size_bytes BETWEEN 1 AND 16777216)
    OR (media_type = 'VIDEO' AND mime_type = 'video/mp4' AND size_bytes BETWEEN 1 AND 33554432)
  ),
  checksum text NOT NULL CHECK (checksum ~ '^[0-9a-f]{64}$'),
  created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
  upload_expires_at timestamptz NOT NULL DEFAULT clock_timestamp() + interval '24 hours',
  message_id uuid,
  storage_purged_at timestamptz,
  CHECK (message_id IS NULL OR storage_purged_at IS NULL),
  UNIQUE (owner_id, conversation_id, operation_id),
  FOREIGN KEY (conversation_id, owner_id) REFERENCES conversation_members(conversation_id, user_id),
  FOREIGN KEY (message_id, conversation_id, owner_id, grant_id)
    REFERENCES direct_text_messages(id, conversation_id, sender_id, authority_binding)
);

-- Retain the upload operation as a tombstone after binary cleanup. An expired operation
-- must never acquire a new attachment identity by retrying its original UUID.
CREATE INDEX media_candidate_expired_unlinked
  ON media_candidate_uploads(upload_expires_at, id)
  WHERE message_id IS NULL AND storage_purged_at IS NULL;

CREATE TABLE media_candidate_chunks (
  attachment_id uuid NOT NULL REFERENCES media_candidate_uploads(id),
  chunk_no integer NOT NULL CHECK (chunk_no BETWEEN 0 AND 511),
  payload bytea NOT NULL CHECK (octet_length(payload) BETWEEN 1 AND 65536),
  PRIMARY KEY (attachment_id, chunk_no)
);
