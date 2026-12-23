DO $$ BEGIN
 IF EXISTS(SELECT FROM lab_typed) THEN RAISE EXCEPTION 'Legacy typed lane requires independent reconciliation'; END IF;
END $$;
CREATE TABLE premium_canonical(
 message uuid PRIMARY KEY REFERENCES lab_typed(id),
 conversation uuid NOT NULL, direct_id uuid, group_id uuid,
 CHECK(num_nonnulls(direct_id,group_id)=1 AND coalesce(direct_id,group_id)=message),
 FOREIGN KEY(conversation,direct_id) REFERENCES direct_text_messages(conversation_id,id),
 FOREIGN KEY(conversation,group_id) REFERENCES group_candidate_text_messages(conversation_id,id)
);
CREATE VIEW premium_kinds AS
 SELECT c.message mid,o.kind FROM premium_canonical c JOIN lab_typed t ON t.id=c.message
 JOIN candidate_typed_operation o USING(actor,operation)
 UNION ALL SELECT message_id,case when media_type like 'image/%' then 'IMAGE'
 when media_type like 'video/%' then 'VIDEO' else 'FILE' end
 FROM candidate_group_upload WHERE message_id IS NOT NULL AND ordinal=0;
