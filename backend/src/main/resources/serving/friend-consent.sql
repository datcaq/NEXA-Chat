-- Disposable candidate overlay only. Apply once after relationship schema.
BEGIN;
SET LOCAL search_path = nexa_relationship_candidate, public;
ALTER TABLE direct_disclosure_policies
  ADD COLUMN friendship_request uuid REFERENCES friend_requests(id),
  ADD COLUMN friendship_start bigint CHECK (friendship_start > 0),
  ADD COLUMN restricted boolean NOT NULL DEFAULT false,
  ADD COLUMN withdrawn boolean NOT NULL DEFAULT false;

-- No automatic historical grants. Called by the fenced writer on a single accepted request.
CREATE FUNCTION apply_friendship_consent(pid uuid, rid uuid, preview boolean)
RETURNS text LANGUAGE plpgsql SET search_path = pg_catalog,nexa_relationship_candidate AS $$
DECLARE start_seq bigint; n int;
BEGIN
  IF NOT EXISTS(SELECT FROM friendships f JOIN friend_requests r USING(pair_id)
      WHERE f.pair_id=pid AND f.active AND r.id=rid AND r.status='ACCEPTED' AND r.resolved_at IS NOT NULL)
    THEN RETURN 'UNPROVEN'; END IF;
  IF EXISTS(SELECT FROM direct_disclosure_policies WHERE pair_id=pid AND (friendship_request IS NULL OR restricted))
    THEN RETURN 'EXPLICIT'; END IF;
  IF EXISTS(SELECT FROM direct_disclosure_policies WHERE pair_id=pid AND NOT withdrawn)
    THEN RETURN 'RECORDED'; END IF;
  IF EXISTS(SELECT FROM direct_disclosure_policies WHERE pair_id=pid AND friendship_request=rid)
    THEN RETURN 'STALE'; END IF;
  SELECT coalesce(c.last_sequence,0)+1 INTO STRICT start_seq FROM relationship_pairs p
    LEFT JOIN public.direct_pairs c USING(account_low,account_high) WHERE p.id=pid;
  IF preview THEN RETURN 'ELIGIBLE'; END IF;
  INSERT INTO direct_disclosure_policies AS d
      (pair_id,actor_is_low,open_permit,metadata_visible,history_visible,requested_scope_visible,
       fresh_original_permit,metadata_revision,history_revision,friendship_request,friendship_start)
    SELECT pid,side,true,true,true,true,true,1,1,rid,start_seq FROM (VALUES(true),(false)) s(side)
    ON CONFLICT(pair_id,actor_is_low) DO UPDATE SET open_permit=true,metadata_visible=true,
      history_visible=true,requested_scope_visible=true,fresh_original_permit=true,
      metadata_revision=d.metadata_revision+1,history_revision=d.history_revision+1,
      friendship_request=rid,friendship_start=start_seq,withdrawn=false
    WHERE d.friendship_request IS NOT NULL AND d.withdrawn;
  GET DIAGNOSTICS n=ROW_COUNT;
  IF n<>2 THEN RAISE EXCEPTION 'incomplete friendship directions'; END IF;
  RETURN 'APPLIED';
END $$;

CREATE FUNCTION friend_history_start() RETURNS trigger LANGUAGE plpgsql
SET search_path=pg_catalog,nexa_relationship_candidate AS $$
BEGIN
  INSERT INTO direct_history_intervals(pair_id,actor_is_low,conversation_id,first_sequence,last_sequence,opened_revision)
    SELECT d.pair_id,d.actor_is_low,NEW.conversation_id,d.friendship_start,9223372036854775807,d.history_revision
    FROM direct_disclosure_policies d WHERE d.pair_id=NEW.pair_id AND d.actor_is_low=NEW.actor_is_low
      AND d.friendship_request IS NOT NULL AND d.history_visible AND NOT d.withdrawn
      AND NOT EXISTS(SELECT FROM direct_history_intervals i WHERE i.pair_id=d.pair_id
        AND i.actor_is_low=d.actor_is_low AND i.closed_revision IS NULL);
  RETURN NEW;
END $$;
CREATE TRIGGER friend_history AFTER INSERT ON direct_authority_grants
FOR EACH ROW EXECUTE FUNCTION friend_history_start();

CREATE FUNCTION withdraw_friendship() RETURNS trigger LANGUAGE plpgsql
SET search_path=pg_catalog,nexa_relationship_candidate AS $$
BEGIN
  UPDATE direct_history_intervals i SET closed_at=greatest(clock_timestamp(),opened_at),
    closed_revision=greatest(i.opened_revision+1,d.history_revision+1)
    FROM direct_disclosure_policies d WHERE i.pair_id=NEW.pair_id AND i.closed_revision IS NULL
    AND d.pair_id=i.pair_id AND d.actor_is_low=i.actor_is_low AND d.friendship_request IS NOT NULL;
  UPDATE direct_disclosure_policies SET open_permit=false,metadata_visible=false,history_visible=false,
    requested_scope_visible=false,fresh_original_permit=false,withdrawn=true,
    metadata_revision=metadata_revision+1,history_revision=history_revision+1
    WHERE pair_id=NEW.pair_id AND friendship_request IS NOT NULL;
  RETURN NEW;
END $$;
CREATE TRIGGER friend_end AFTER UPDATE OF active ON friendships
FOR EACH ROW WHEN (OLD.active AND NOT NEW.active) EXECUTE FUNCTION withdraw_friendship();

CREATE FUNCTION explicit_friend_restriction() RETURNS trigger LANGUAGE plpgsql
SET search_path=pg_catalog,nexa_relationship_candidate AS $$
BEGIN
  IF OLD.friendship_request IS NOT NULL AND NEW.friendship_request=OLD.friendship_request
     AND NEW.withdrawn=OLD.withdrawn THEN
    NEW.restricted=true;
    IF NOT (NEW.open_permit AND NEW.metadata_visible) THEN
      UPDATE direct_authority_grants SET lifecycle='RETIRED',retired_at=greatest(issued_at,clock_timestamp())
        WHERE pair_id=NEW.pair_id AND actor_is_low=NEW.actor_is_low AND lifecycle='ACTIVE';
    END IF;
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER friend_explicit BEFORE UPDATE OF open_permit,metadata_visible,history_visible,
 requested_scope_visible,fresh_original_permit ON direct_disclosure_policies
FOR EACH ROW EXECUTE FUNCTION explicit_friend_restriction();
COMMIT;