\set ON_ERROR_STOP on
BEGIN READ ONLY;
DO $$
BEGIN
  IF current_database() <> 'nexa_day7_android_disposable' THEN
    RAISE EXCEPTION 'This query is scoped to the Day 7 disposable database';
  END IF;
END
$$;

SELECT c.last_sequence AS persisted_watermark,
       m.conversation_id, m.id AS message_id, m.client_message_id,
       m.sender_id, m.server_sequence, m.created_at
FROM public.direct_pairs c
JOIN public.direct_text_messages m ON m.conversation_id = c.conversation_id
WHERE c.conversation_id = :'conversation_id'::uuid
ORDER BY m.server_sequence;

SELECT count(*) AS message_rows, count(DISTINCT server_sequence) AS distinct_sequences
FROM public.direct_text_messages
WHERE conversation_id = :'conversation_id'::uuid;
COMMIT;
