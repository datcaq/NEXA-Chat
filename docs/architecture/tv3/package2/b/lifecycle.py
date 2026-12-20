"""Run last. Consumes C in an isolated account fixture. No delivery to a phone."""
from pathlib import Path
import time,base64
from cryptography.hazmat.primitives.ciphers.aead import AESGCM
src=Path("docs/architecture/tv3/final-runtime/runtime/serving_probe.py").read_text()
exec(src.split("caps=")[0])
assert config["services"]["app"]["environment"]["NEXA_PACKAGE2_ACCOUNTS_ENABLED"]=="true"
assert not config["services"]["db"].get("ports")
def receive(phone,purpose):
    end=time.monotonic()+8
    while True:
        row=sql(f"""select encode(d.digest,'hex')||':'||encode(d.sealed,'hex')
            from p2_private_dispatch d join p2_account_challenge c using(digest)
            where c.actor='{ids[2]}' and c.purpose='{purpose}' and c.expires_at>clock_timestamp()""")
        if row:break
        assert time.monotonic()<end
        time.sleep(.2)
    digest,body=map(bytes.fromhex,row.split(":"))
    text=AESGCM((root/"dispatch-key").read_bytes()).decrypt(body[:12],body[12:],digest).decode()
    address,intent,code=text.split(" ")
    assert address==phone and intent==purpose
    return code
old=list(credentials)[2]
pw=secrets.token_urlsafe(30)
api="/api/v1/"
def signin(number):
    return two.request("POST",api+"auth/login",200,body=dict(phoneE164=number,password=pw))["accessToken"]
one.request("POST",api+"auth/recovery/request",202,body=dict(phone=old))
proof=receive(old,"RESET")
two.request("POST",api+"auth/recovery/reset",204,body=dict(token=proof,password=pw))
one.request("POST",api+"auth/recovery/reset",400,body=dict(token=proof,password=secrets.token_urlsafe(30)))
one.request("GET",api+"users/me",401,c)
user=signin(old)
new="+12025550158"
one.request("POST",api+"users/me/phone/request",202,user,dict(phone=new,password=pw))
proof=receive(new,"PHONE")
two.request("POST",api+"users/me/phone/confirm",204,user,dict(phone=new,token=proof))
one.request("GET",api+"users/me",401,user)
user=signin(new)
assert one.request("GET",api+"users/me",200,user)["id"]==ids[2]
print("PASS disposable encrypted recovery, reset replay denial, change phone, stable identity, session retirement")
op=str(uuid4())
one.request("POST",api+"users/me/deletion-requests",202,user,dict(password=pw,operationId=op,confirmed=True))
two.request("GET",api+"users/me",401,user)
assert sql(f"select due_at-started_at=interval '720 hours' from p2_account_grace where actor='{ids[2]}'")=="t"
for key,status in [(secrets.token_urlsafe(22),400),(pw,204),(pw,400)]:
    two.request("POST",api+"auth/deletion/cancel",status,body=dict(operationId=op,password=key,phone=new))
assert sql(f"select state from p2_account_grace where actor='{ids[2]}'")=="CANCELLED"
assert sql("select count(*) from p2_private_dispatch")=="0"
print("PASS 720h grace, password reauthentication, cancellation replay denial and no session restore")
