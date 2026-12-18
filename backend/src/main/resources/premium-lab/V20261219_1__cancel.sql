CREATE TABLE premium_cancelled_upload(
 actor uuid NOT NULL, operation uuid NOT NULL, conversation_id uuid NOT NULL,
 period uuid NOT NULL, visibility bigint NOT NULL, PRIMARY KEY(actor,operation)
);
