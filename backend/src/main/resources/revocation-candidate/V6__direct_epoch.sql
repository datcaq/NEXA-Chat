-- Disposable candidate. Last committed epoch coalesces all older retirements.
CREATE TABLE public.direct_retirements (
  conversation_id uuid PRIMARY KEY REFERENCES public.direct_pairs(conversation_id),
  epoch bigint NOT NULL CHECK (epoch > 0)
);
CREATE FUNCTION public.record_direct_retirement() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  INSERT INTO public.direct_retirements AS r(conversation_id,epoch)
  SELECT d.conversation_id,1 FROM public.direct_pairs d
  JOIN nexa_relationship_candidate.relationship_pairs p USING(account_low,account_high)
  WHERE p.id=NEW.pair_id
  ON CONFLICT(conversation_id) DO UPDATE SET epoch=r.epoch+1;
  RETURN NEW;
END $$;
CREATE TRIGGER retire_direct AFTER INSERT ON nexa_relationship_candidate.user_blocks
FOR EACH ROW EXECUTE FUNCTION public.record_direct_retirement();
