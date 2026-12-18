DO $$
BEGIN
 IF NOT EXISTS(SELECT FROM serving_revision WHERE version=1) OR
   EXISTS(SELECT FROM pg_constraint WHERE contype='f' AND NOT convalidated) OR
   EXISTS(SELECT FROM pg_index WHERE NOT indisvalid) THEN RAISE EXCEPTION 'Invalid metadata'; END IF;
 IF EXISTS(
    SELECT FROM media_candidate_uploads u LEFT JOIN direct_text_messages m
     ON m.id=u.message_id AND m.conversation_id=u.conversation_id AND m.sender_id=u.owner_id
    WHERE u.storage_purged_at IS NULL AND
     ((u.message_id IS NOT NULL AND m.id IS NULL) OR
      (SELECT encode(sha256(string_agg(payload,''::bytea ORDER BY chunk_no)),'hex')
       FROM media_candidate_chunks c WHERE c.attachment_id=u.id) IS DISTINCT FROM u.checksum)
 ) THEN RAISE EXCEPTION 'Attachment evidence failed'; END IF;
END $$;
SELECT count(*) AS messages FROM direct_text_messages;
SELECT count(*) AS attachments,coalesce(sum(size_bytes),0) AS bytes FROM media_candidate_uploads WHERE storage_purged_at IS NULL;
