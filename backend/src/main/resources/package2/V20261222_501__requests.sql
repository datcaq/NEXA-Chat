create table p2_message_requests (
  request_id uuid primary key,
  sender uuid not null references nexa_auth_candidate.accounts(user_id),
  recipient uuid not null references nexa_auth_candidate.accounts(user_id),
  state text not null check (state in ('PENDING','ACCEPTED','REJECTED','EXPIRED')),
  revision bigint not null default 1 check (revision>0),
  created_at timestamptz not null default statement_timestamp(),
  expires_at timestamptz not null check (expires_at>created_at),
  decided_at timestamptz,
  retired boolean not null default false,
  check (sender<>recipient),
  check ((state='PENDING')=(decided_at is null))
);
create unique index p2_pending_pair on p2_message_requests(least(sender,recipient),greatest(sender,recipient))
  where state='PENDING' and not retired;
create index p2_requests_in on p2_message_requests(recipient,created_at desc,request_id desc);
create index p2_requests_out on p2_message_requests(sender,created_at desc,request_id desc);
create table p2_request_operations (
  actor uuid not null references nexa_auth_candidate.accounts(user_id),
  operation uuid not null,
  fingerprint text not null,
  request_id uuid not null references p2_message_requests,
  primary key(actor,operation)
);
create index p2_request_operation_target on p2_request_operations(request_id);
-- Block retirement is permanent even after unblock. No new relationship model.
create function p2_retire_blocked_requests() returns trigger language plpgsql as $$
begin
  update public.p2_message_requests r set retired=true
  from nexa_relationship_candidate.relationship_pairs p where p.id=new.pair_id and
  least(r.sender,r.recipient)=p.account_low and greatest(r.sender,r.recipient)=p.account_high and not r.retired;
  return new;
end $$;
create trigger p2_retire_on_block after insert on nexa_relationship_candidate.user_blocks
  for each row execute function p2_retire_blocked_requests();
