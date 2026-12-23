-- Existing ended calls must not reserve future participant slots.
UPDATE p2_participant p SET departed=c.ended FROM p2_call c
WHERE c.id=p.call_id AND c.ended IS NOT NULL AND p.departed IS NULL;

CREATE FUNCTION p2_release_call_slots() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  UPDATE public.p2_participant SET departed=NEW.ended
  WHERE call_id=NEW.id AND departed IS NULL;
  RETURN NEW;
END $$;
CREATE TRIGGER p2_release_call_slots AFTER UPDATE OF ended ON p2_call
FOR EACH ROW WHEN (OLD.ended IS NULL AND NEW.ended IS NOT NULL)
EXECUTE FUNCTION p2_release_call_slots();

CREATE FUNCTION p2_disband_calls() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  PERFORM pg_advisory_xact_lock(hashtextextended(NEW.conversation_id::text,505));
  UPDATE public.p2_call SET ended=clock_timestamp(),state='ENDED',revision=revision+1
  WHERE lane='GROUP' AND room=NEW.conversation_id AND ended IS NULL;
  RETURN NEW;
END $$;
CREATE TRIGGER p2_disband_calls AFTER INSERT ON p2_group_closures
FOR EACH ROW EXECUTE FUNCTION p2_disband_calls();

UPDATE p2_call SET ended=clock_timestamp(),state='ENDED',revision=revision+1
WHERE lane='GROUP' AND ended IS NULL AND room IN (SELECT conversation_id FROM p2_group_closures);
CREATE UNIQUE INDEX p2_participant_busy ON p2_participant(actor) WHERE departed IS NULL;
CREATE INDEX p2_terminal_retention ON p2_call(ended,id) WHERE ended IS NOT NULL;
