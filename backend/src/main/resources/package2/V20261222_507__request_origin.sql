alter table nexa_relationship_candidate.direct_consents
    add column request_origin uuid unique references public.p2_message_requests(request_id);
create function public.p2_drop_retired_consent() returns trigger language plpgsql as $$
begin
  delete from nexa_relationship_candidate.direct_consents where request_origin=new.request_id;
  return new;
end $$;
create trigger p2_drop_retired_consent after update of retired on public.p2_message_requests
  for each row when (new.retired and not old.retired) execute function public.p2_drop_retired_consent();
