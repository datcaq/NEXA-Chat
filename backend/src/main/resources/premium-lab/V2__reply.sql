CREATE UNIQUE INDEX candidate_direct_scope ON direct_text_messages(conversation_id,id);
CREATE TABLE candidate_direct_reply (
 conversation_id uuid NOT NULL, child uuid PRIMARY KEY, parent uuid NOT NULL CHECK (child<>parent),
 FOREIGN KEY(conversation_id,child) REFERENCES direct_text_messages(conversation_id,id),
 FOREIGN KEY(conversation_id,parent) REFERENCES direct_text_messages(conversation_id,id)
);
CREATE UNIQUE INDEX candidate_group_scope ON group_candidate_text_messages(conversation_id,id);
CREATE TABLE candidate_group_reply (
 conversation_id uuid NOT NULL, child uuid PRIMARY KEY, parent uuid NOT NULL CHECK (child<>parent),
 FOREIGN KEY(conversation_id,child) REFERENCES group_candidate_text_messages(conversation_id,id),
 FOREIGN KEY(conversation_id,parent) REFERENCES group_candidate_text_messages(conversation_id,id)
);
