CREATE TABLE candidate_reaction (
 conversation_id uuid NOT NULL, message_id uuid NOT NULL, actor uuid NOT NULL,
 direct_id uuid, group_id uuid, lineage uuid NOT NULL, visibility bigint NOT NULL,
 emoji text, revision bigint NOT NULL CHECK(revision>0), updated_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 PRIMARY KEY(conversation_id,message_id,actor,lineage,visibility),
 FOREIGN KEY(conversation_id,actor) REFERENCES conversation_members(conversation_id,user_id),
 CHECK(num_nonnulls(direct_id,group_id)=1 AND coalesce(direct_id,group_id)=message_id),
 FOREIGN KEY(conversation_id,direct_id) REFERENCES direct_text_messages(conversation_id,id),
 FOREIGN KEY(conversation_id,group_id) REFERENCES group_candidate_text_messages(conversation_id,id)
);
CREATE TABLE candidate_reaction_operation (
 actor uuid NOT NULL, operation uuid NOT NULL, conversation_id uuid NOT NULL, message_id uuid NOT NULL,
 lineage uuid NOT NULL, visibility bigint NOT NULL, emoji text, expected bigint NOT NULL,
 revision bigint NOT NULL, event_id uuid UNIQUE NOT NULL DEFAULT gen_random_uuid(),
 PRIMARY KEY(actor,operation),
 FOREIGN KEY(conversation_id,message_id,actor,lineage,visibility)
 REFERENCES candidate_reaction(conversation_id,message_id,actor,lineage,visibility)
);
