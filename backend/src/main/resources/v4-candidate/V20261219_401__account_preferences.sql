create table v4_password_attempts (
 actor uuid primary key references nexa_auth_candidate.accounts(user_id),
 attempts int not null default 1 check(attempts between 1 and 5),
 until_at timestamptz not null default (clock_timestamp()+interval '5 minutes')
);
create table v4_revision (
 actor uuid references nexa_auth_candidate.accounts(user_id),
 kind text check(kind in ('work','archived')),
 revision bigint not null default 0 check(revision>=0),
 primary key(actor,kind)
);
create table v4_preference (
 actor uuid, kind text, conversation uuid, authority uuid,
 primary key(actor,kind,conversation,authority),
 foreign key(actor,kind) references v4_revision
);
create table v4_operation (
 actor uuid, kind text not null, operation uuid,
 conversation uuid not null, authority uuid not null, desired boolean not null,
 expected bigint not null check(expected>=0), result bigint not null check(result>=expected),
 primary key(actor,operation),
 foreign key(actor,kind) references v4_revision
);
