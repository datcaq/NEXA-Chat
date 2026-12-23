CREATE TABLE candidate_delivery (
 event_id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
 actor_id uuid NOT NULL REFERENCES users(id), conversation_id uuid NOT NULL,
 lineage uuid NOT NULL REFERENCES nexa_relationship_candidate.direct_authority_grants(id),
 visibility bigint NOT NULL, message_id uuid NOT NULL REFERENCES direct_text_messages(id),
 revision bigint NOT NULL CHECK (revision>0),
 UNIQUE(actor_id,conversation_id,lineage,visibility,revision),
 UNIQUE(actor_id,conversation_id,lineage,visibility,message_id)
);
CREATE FUNCTION candidate_delivery_event() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 -- RecipientProgress serializes writes on this actor's lineage before receipt insertion.
 INSERT INTO candidate_delivery(actor_id,conversation_id,lineage,visibility,message_id,revision)
 SELECT NEW.actor_id, NEW.conversation_id, NEW.authority_lineage_id, NEW.visibility_revision,
        NEW.message_id, coalesce(max(revision),0)+1 FROM candidate_delivery
 WHERE actor_id=NEW.actor_id AND conversation_id=NEW.conversation_id
   AND lineage=NEW.authority_lineage_id AND visibility=NEW.visibility_revision;
 RETURN NEW;
END $$;
CREATE TRIGGER candidate_delivery_insert AFTER INSERT ON premium_recipient_receipt
 FOR EACH ROW WHEN (NEW.conversation_type='DIRECT' AND NEW.kind='DELIVERED')
 EXECUTE FUNCTION candidate_delivery_event();
