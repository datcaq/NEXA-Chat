CREATE TABLE premium_upload_lease (
 id uuid PRIMARY KEY, actor uuid NOT NULL, bytes bigint NOT NULL CHECK(bytes>0), deadline timestamptz NOT NULL
);
CREATE INDEX premium_lease_actor ON premium_upload_lease(actor,deadline);
CREATE VIEW premium_object_usage AS
 SELECT actor,octet_length(content)::bigint bytes,message_id IS NULL pending FROM candidate_group_upload
 UNION ALL SELECT actor,octet_length(content)::bigint,expires_at<>'infinity' FROM candidate_typed_operation WHERE kind='VOICE';
CREATE TABLE premium_storage_policy(
 singleton boolean PRIMARY KEY DEFAULT true CHECK(singleton),
 staged bigint NOT NULL CHECK(staged>0), stored bigint NOT NULL CHECK(stored>0),
 max_file bigint NOT NULL CHECK(max_file>0), active integer NOT NULL CHECK(active>0),
 pending integer NOT NULL CHECK(pending>0), capacity bigint NOT NULL, reserve bigint NOT NULL CHECK(reserve>=0 AND reserve<capacity)
);
CREATE FUNCTION premium_check_budget(owner_id uuid) RETURNS void LANGUAGE plpgsql AS $$
DECLARE p premium_storage_policy%ROWTYPE;
BEGIN
 SELECT * INTO STRICT p FROM premium_storage_policy FOR UPDATE;
 IF (SELECT coalesce(sum(bytes),0) FROM premium_object_usage WHERE actor=owner_id AND NOT pending)>p.stored
 OR (SELECT coalesce(sum(bytes),0) FROM premium_object_usage WHERE actor=owner_id AND pending)>p.staged
 OR (SELECT count(*) FROM premium_object_usage WHERE actor=owner_id AND pending)>p.pending
 OR (SELECT coalesce(sum(bytes),0) FROM premium_object_usage)>p.capacity-p.reserve THEN
   RAISE EXCEPTION 'budget' USING ERRCODE='P4201';
 END IF;
END $$;
CREATE FUNCTION premium_check_object() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF NEW.content IS NOT NULL THEN
   PERFORM premium_check_budget(NEW.actor);
 END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER premium_files AFTER INSERT OR UPDATE ON candidate_group_upload
 FOR EACH ROW EXECUTE FUNCTION premium_check_object();
CREATE TRIGGER premium_voice AFTER INSERT OR UPDATE ON candidate_typed_operation
 FOR EACH ROW EXECUTE FUNCTION premium_check_object();
