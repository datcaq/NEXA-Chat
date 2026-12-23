CREATE TABLE candidate_group_upload (
 id uuid PRIMARY KEY, conversation_id uuid NOT NULL, actor uuid NOT NULL, period uuid NOT NULL,
 visibility bigint NOT NULL, media_type text NOT NULL, checksum char(64) NOT NULL,
 content bytea NOT NULL CHECK(octet_length(content)>0), expires_at timestamptz NOT NULL,
 message_id uuid, ordinal int CHECK(ordinal>=0),
 CHECK ((message_id IS NULL)=(ordinal IS NULL)),
 FOREIGN KEY(period,conversation_id,actor) REFERENCES group_candidate_membership_periods(id,conversation_id,user_id),
 FOREIGN KEY(conversation_id,message_id) REFERENCES group_candidate_text_messages(conversation_id,id),
 UNIQUE(message_id,ordinal)
);
CREATE INDEX candidate_expiry ON candidate_group_upload(expires_at) WHERE message_id IS NULL;

ALTER TABLE candidate_group_upload ADD COLUMN operation uuid NOT NULL DEFAULT gen_random_uuid(),
 ADD UNIQUE(actor,operation);
