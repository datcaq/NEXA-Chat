CREATE TABLE candidate_typed_operation (
 actor uuid NOT NULL, operation uuid NOT NULL, conversation_id uuid NOT NULL, lineage uuid NOT NULL,
 visibility bigint NOT NULL, kind text NOT NULL CHECK(kind IN ('LOCATION','VOICE')),
 fingerprint char(64) NOT NULL, latitude numeric, longitude numeric, accuracy numeric,
 content bytea, expires_at timestamptz, PRIMARY KEY(actor,operation),
 FOREIGN KEY(conversation_id,actor) REFERENCES conversation_members(conversation_id,user_id),
 CHECK((kind='LOCATION' AND latitude IS NOT NULL AND latitude BETWEEN -90 AND 90
         AND longitude IS NOT NULL AND longitude BETWEEN -180 AND 180 AND (accuracy IS NULL OR accuracy>=0)
         AND content IS NULL AND expires_at IS NULL)
    OR (kind='VOICE' AND latitude IS NULL AND longitude IS NULL AND accuracy IS NULL
         AND content IS NOT NULL AND expires_at IS NOT NULL AND encode(sha256(content),'hex')=fingerprint))
);
