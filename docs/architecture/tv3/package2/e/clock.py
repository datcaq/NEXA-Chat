"""Controlled throttle boundary in an isolated PostgreSQL instance. No global clock edits."""
from pathlib import Path
from concurrent.futures import ThreadPoolExecutor
exec(Path(__file__).with_name("recovery.py").read_text().split("call=start()")[0])
assert not config["services"]["db"].get("ports")
assert config["services"]["app"]["environment"]["NEXA_PACKAGE2_ISOLATED"]=="true"
key=start()
first=A.lease(key)
A.lease(key,404)
def rewind():
    # Model the incident where only two DB seconds elapsed in six host seconds.
    assert sql(f"""update p2_call_route set caller_lease=clock_timestamp()-interval '2 seconds'
       where call_id='{key}' and caller='{ids[0]}' and caller_gen='{A.scope["connectionGeneration"]}' returning 1""")=="1"
def witness():
    line=sql(f"""select c.state,r.xmin::text,clock_timestamp(),caller_lease,
      clock_timestamp()>caller_lease+interval '5 seconds',s.revoked_at is null,
      h.generation=r.caller_gen,h.lineage=r.caller_grant,h.visibility=r.caller_rev
      from p2_call_route r join p2_call c on c.id=r.call_id
      join nexa_auth_candidate.sessions s on s.id=r.caller_sid
      join p2_call_channel h on h.room=c.room and h.actor=r.caller where r.call_id='{key}'""")
    print("WITNESS",line)
    return line.split("|")
time.sleep(5.2)
rewind()
before=witness()
assert before[-5:]==["f","t","t","t","t"]
t=time.monotonic()
assert A.lease(key)!=first
after=witness()
assert after[1]!=before[1] and after[0]=="ACCEPTED"
assert sql(f"select caller_lease>'{before[3]}'::timestamptz+interval '5 seconds' from p2_call_route where call_id='{key}'")=="t"
print("PASS shared throttle strict after catch-up, monotonic elapsed",time.monotonic()-t)
time.sleep(5.2)
rewind()
with ThreadPoolExecutor(1) as pool:
    renewal=pool.submit(A.lease,key,404)
    # Neither the room fence nor the session is held during the bounded wait.
    time.sleep(.4)
    B.op("HANGUP",key)
    A.receive("HANGUP",key)
    assert not renewal.done()
    renewal.result(timeout=8)
assert witness()[0]=="ENDED"
A.ws.close();B.ws.close()
print("PASS peer hangup committed during wait, stale renewal denied")
