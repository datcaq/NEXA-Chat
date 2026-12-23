"""Isolated serving, after public_settlement. Emulate a backward clock without changing host time."""
from pathlib import Path
src=Path(__file__).with_name("public_settlement.py").read_text()
exec(src.split("for tx,rx in")[0])
file=upload(two)
key=str(uuid4())
body=dict(clientMessageId=key,type="MEDIA",body="",attachmentIds=[file],replyToMessageId=None)
state=f"""select last_sequence,message_id is null,storage_purged_at is null,
  created_at>clock_timestamp(),upload_expires_at>clock_timestamp()
  from direct_pairs p join media_candidate_uploads u using(conversation_id)
  where u.id='{file}'"""
original=sql(f"select created_at from media_candidate_uploads where id='{file}'")
sql(f"update media_candidate_uploads set created_at=clock_timestamp()+interval '5 minutes' where id='{file}'")
before=sql(state)
require(before.endswith("|t|t|t|t"),"future fixture")
one.request("POST",messages,404,a,body,auth)
require(sql(state)==before,"clock rejection consumed sequence or linked")
tag=hashlib.sha256(key.encode()).hexdigest()[:16]
lines=docker("logs","--no-color","app").decode().splitlines()
matches=[x.split("MEDIA_DENIED ",1)[1] for x in lines if "MEDIA_DENIED " in x and "request="+tag in x]
require(len(matches)==1 and all(x in matches[0] for x in
    ("phase=LOCK","decision=Decision[observed=","future_creation=true","expired=false","same_owner=true","same_room=true",
     "same_grant=true","same_generation=true","purged=false","linked=false","visible=true"))
     and "session=absent" not in matches[0],"missing settlement facts")
print("PASS simulated backward clock concealed, no sequence change",matches[0])
sql(f"update media_candidate_uploads set created_at='{original}' where id='{file}'")
# Exercise the separate post-allocation LINK guard on exactly this disposable operation.
witness="clock_"+uuid4().hex
baseline=sql(state)
require(baseline.endswith("|t|t|f|t"),"original fixture")
sql(f"""begin;
create function {witness}() returns trigger language plpgsql as $$
begin
  update media_candidate_uploads set created_at=clock_timestamp()+interval '5 minutes' where id='{file}';
  return new;
end $$;
create trigger {witness} after insert on direct_text_messages for each row
when (new.client_message_id='{key}') execute function {witness}();
commit;""")
try:
    one.request("POST",messages,404,a,body,auth)
    require(sql(state)==baseline,"LINK change leaked across rollback")
    require(sql(f"select count(*) from direct_text_messages where client_message_id='{key}'")=="0","message leaked")
    matches=[x.split("MEDIA_DENIED ",1)[1] for x in docker("logs","--no-color","app").decode().splitlines()
             if "MEDIA_DENIED phase=LINK" in x and "request="+tag in x]
    require(len(matches)==1 and "decision=Decision[observed=" in matches[0] and
            "future_creation=true, expired=false]" in matches[0],"LINK predicate missing")
    print("PASS LINK future creation rolls back message, sequence and linkage",matches[0])
finally:
    sql(f"begin; drop trigger {witness} on direct_text_messages; drop function {witness}(); commit;")
created=one.request("POST",messages,201,a,body,auth)
require(two.request("POST",messages,200,a,body,auth)==created,"replay")
print("PASS original clock restored, 201 and 200 on identical operation")
