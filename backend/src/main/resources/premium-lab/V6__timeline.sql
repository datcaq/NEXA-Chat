CREATE TABLE lab_stream(conversation_id uuid PRIMARY KEY, seq bigint NOT NULL CHECK(seq>0));
CREATE TABLE lab_typed(
 id uuid PRIMARY KEY, actor uuid NOT NULL, operation uuid NOT NULL, conversation_id uuid NOT NULL,
 seq bigint NOT NULL, created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 UNIQUE(actor,operation), UNIQUE(conversation_id,seq),
 FOREIGN KEY(actor,operation) REFERENCES candidate_typed_operation(actor,operation)
);
CREATE TABLE lab_audience(
 message uuid REFERENCES lab_typed(id), viewer uuid NOT NULL, lineage uuid NOT NULL,
 visibility bigint NOT NULL, PRIMARY KEY(message,viewer)
);
CREATE INDEX lab_viewer ON lab_audience(viewer,lineage,visibility);
