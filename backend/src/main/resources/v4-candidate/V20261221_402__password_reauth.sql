create table v4_reauth (
  digest bytea primary key check(octet_length(digest)=32),
  actor uuid not null references nexa_auth_candidate.accounts(user_id),
  session_id uuid not null references nexa_auth_candidate.sessions(id) on delete cascade,
  purpose text not null check (purpose='PASSWORD_CHANGE'),
  credential bytea not null check(octet_length(credential)=32),
  expires_at timestamptz not null
);
create index v4_reauth_owner on v4_reauth(actor,expires_at);
