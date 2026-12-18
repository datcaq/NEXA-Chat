"""Storage-only evidence. No host endpoint, published port, external volume or runtime authorization."""
import os
from pathlib import Path
import secrets
import subprocess
import time
import uuid

image = "postgres:16.16-alpine"
label = "tv3-progress-" + uuid.uuid4().hex
root = Path("backend/src")


def docker(*args, stdin=None, **options):
    result = subprocess.run(["docker", *args], input=stdin, capture_output=True, text=True,
                            encoding="utf8", timeout=90, **options)
    if result.returncode:
        raise RuntimeError(result.stderr[-1000:])
    return result.stdout.strip()


def query(statement):
    return docker("exec", "-i", container, "psql", "-XqAt", "-v", "ON_ERROR_STOP=1",
                  "-U", "postgres", "-d", "progress_disposable", stdin=statement)


def ready():
    for _ in range(100):
        try:
            docker("exec", container, "pg_isready", "-h", "127.0.0.1", "-U", "postgres",
                   "-d", "progress_disposable")
            version = query("show server_version;")
            if version.split()[0] != "16.16":
                raise ValueError(version)
            print("PostgreSQL", version)
            return
        except RuntimeError:
            time.sleep(0.3)
    raise TimeoutError("Database startup")


schema = [
    "main/resources/db/migration/V1__shared_conversations_and_group_invitations.sql",
    "test/resources/db/direct-candidate/V2__direct_text_candidate.sql",
    "main/resources/auth-schema/schema-candidate.sql",
    "test/resources/db/relationship-candidate/schema-candidate.sql",
    "test/resources/db/groups-candidate/membership-periods.sql",
    "test/resources/db/groups-candidate/group-text.sql",
    "test/resources/db/groups-candidate/g14-current-send.sql",
    "test/resources/db/groups-candidate/g14-prospective-cutoff.sql",
    "main/resources/premium-candidate/V20261218_1__recipient_progress.sql",
]

seed = """
begin;
insert into users values (gen_random_uuid()), (gen_random_uuid());
insert into conversations values (gen_random_uuid(),'GROUP','Storage probe',null,now(),now());
insert into conversation_members(id,conversation_id,user_id,role,status,joined_at)
select gen_random_uuid(),c.id,u.id,case when row_number() over ()=1 then 'OWNER' else 'MEMBER' end,
'ACTIVE',now() from conversations c cross join users u;
update group_candidate_streams set last_sequence=20000;
insert into group_candidate_text_messages
(id,conversation_id,sender_id,sender_period_id,client_message_id,payload,server_sequence,current_send)
select gen_random_uuid(),p.conversation_id,p.user_id,p.id,gen_random_uuid(),'test',i,true
from group_candidate_membership_periods p join conversation_members cm using(conversation_id,user_id)
cross join generate_series(1,20000) i where cm.role='OWNER';
insert into premium_actor_lineage
select user_id,'GROUP',conversation_id,p.id,null,p.id from group_candidate_membership_periods p
join conversation_members cm using(conversation_id,user_id) where cm.role='MEMBER';
insert into premium_read_cursor
select actor_id,conversation_type,l.conversation_id,authority_lineage_id,p.visibility_revision,19900,m.id,1,now()
from premium_actor_lineage l join group_candidate_membership_periods p on p.id=l.period_id
join group_candidate_text_messages m on m.conversation_id=l.conversation_id and m.server_sequence=19900;
insert into premium_recipient_receipt
select actor_id,conversation_type,conversation_id,authority_lineage_id,visibility_revision,
through_message_id,k,now() from premium_read_cursor cross join (values ('READ'),('DELIVERED')) t(k);
commit;
begin;
update premium_read_cursor set revision=2,read_through_sequence=20000;
rollback;
do $$
begin
  begin
    update premium_actor_lineage set period_id=gen_random_uuid(),authority_lineage_id=gen_random_uuid();
    raise exception 'invalid period accepted';
  exception when foreign_key_violation or check_violation then null;
  end;
end $$;
analyze;
"""

proof = """
select read_through_sequence,revision,
(select count(*) from premium_recipient_receipt where kind='DELIVERED'),
(select count(*) from premium_recipient_receipt where kind='READ'),
(select count(*) from group_candidate_text_messages m
join group_candidate_membership_periods p using(conversation_id)
where p.id=c.authority_lineage_id and p.user_id=c.actor_id and p.ended_at is null
and m.sender_id<>c.actor_id and m.server_sequence>=p.first_visible_sequence
and m.server_sequence>c.read_through_sequence and m.server_sequence<=20000)
from premium_read_cursor c;
"""

container = docker("run", "-d", "--network", "none", "--label", "nexa.probe=" + label,
                   "-e", "POSTGRES_DB=progress_disposable", "-e", "POSTGRES_PASSWORD", image,
                   env={**os.environ, "POSTGRES_PASSWORD": secrets.token_urlsafe(36)})
try:
    ready()
    legacy, suffix = seed.split("insert into premium_actor_lineage", 1)
    signature = "select count(*),md5(string_agg(md5(row_to_json(m)::text),'' order by server_sequence)) from group_candidate_text_messages m"
    for path in schema:
        if path == schema[-1]:
            query(legacy + "commit;")
            baseline = query(signature)
        query("begin;\n" + (root / path).read_text(encoding="utf-8-sig") + "\ncommit;")
    if not baseline.startswith("20000|") or baseline != query(signature):
        raise ValueError("migration changed existing messages")
    print("existing messages preserved", baseline)
    query("begin; insert into premium_actor_lineage" + suffix)
    before = query(proof)
    print("before restart", before)
    if before != "19900|1|1|1|100":
        raise ValueError("unexpected storage state")
    started = query("select pg_postmaster_start_time();")
    docker("restart", container)
    ready()
    after = query(proof)
    print("after restart", after)
    if before != after or started == query("select pg_postmaster_start_time();"):
        raise ValueError("restart verification failed")
    print(query("explain (analyze,buffers) " + proof))
finally:
    if docker("inspect", "-f", '{{index .Config.Labels "nexa.probe"}}', container) == label:
        docker("rm", "-fv", container)
        print("isolated probe removed")
