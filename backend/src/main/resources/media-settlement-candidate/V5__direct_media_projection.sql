-- Requires the disposable DIRECT V2 and Media R1 tables. Never install on the production line.
ALTER TABLE direct_text_messages
  ADD COLUMN media_items jsonb,
  ADD COLUMN media_fingerprint text,
  ADD CONSTRAINT media_projection_shape CHECK (
    (media_items IS NULL AND media_fingerprint IS NULL) OR
    (media_items IS NOT NULL AND media_fingerprint IS NOT NULL AND
     jsonb_typeof(media_items)='array' AND jsonb_array_length(media_items) BETWEEN 1 AND 10
     AND media_fingerprint ~ '^[0-9a-f]{64}$')
  );
CREATE INDEX media_linked_message ON media_candidate_uploads(message_id) WHERE message_id IS NOT NULL;
