-- Dedicated disposable Package 2 schema only. Preserve the one-owner invariant for live groups.
DO $$ BEGIN
 IF current_database()<>'nexa_day7_android_disposable'
    OR to_regclass('public.premium_serving_opt_in') IS NULL
    OR to_regprocedure('public.group_candidate_check_owner(uuid)') IS NULL
 THEN RAISE EXCEPTION 'Missing isolated lifecycle baseline'; END IF;
END $$;
CREATE OR REPLACE FUNCTION public.group_candidate_check_owner(group_id uuid)
 RETURNS void LANGUAGE plpgsql AS $$
BEGIN
 PERFORM id FROM public.conversations WHERE id=group_id AND type='GROUP' FOR UPDATE;
 IF NOT FOUND THEN RETURN; END IF;
 IF EXISTS (SELECT FROM public.p2_group_closures WHERE conversation_id=group_id) THEN
   IF EXISTS (SELECT FROM public.conversation_members WHERE conversation_id=group_id AND status='ACTIVE')
      OR EXISTS (SELECT FROM public.group_invitations WHERE conversation_id=group_id AND status='PENDING')
   THEN RAISE EXCEPTION 'Closed group still active' USING ERRCODE='23514'; END IF;
 ELSIF (SELECT count(*) FROM public.conversation_members
         WHERE conversation_id=group_id AND role='OWNER' AND status='ACTIVE') <> 1 THEN
   RAISE EXCEPTION 'A group requires one active owner' USING ERRCODE='23514';
 END IF;
END $$;
