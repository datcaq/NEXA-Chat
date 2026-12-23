"""Local disposable C only. No HTTP retrieval, arbitrary identity input or secret output."""
import sys,subprocess,time,re,hashlib,json,secrets,contextlib,shlex,uuid
from pathlib import Path
import yaml
from cryptography.hazmat.primitives.ciphers.aead import AESGCM

def check(value):
    if not value:raise ValueError()

def run(*cmd,data=None,timeout=15):
    return subprocess.run(cmd,input=data,stdout=subprocess.PIPE,stderr=subprocess.PIPE,
                          check=True,timeout=timeout).stdout

def sql(query):
    return run(*docker,"exec","-T","db","psql","-XAtq","-v","ON_ERROR_STOP=1","-U","nexa_staging",
               "-d","nexa_day7_android_disposable",data=query.encode()).decode().strip()

def bind(mixed=False):
    global root,docker,actor,old,new,credentials
    root=Path(sys.argv[1]).resolve(strict=True)
    cfg=root/"compose.yaml"
    config=yaml.safe_load(cfg.read_text())
    project=config["name"]
    check(re.fullmatch("nexa-day7-p0serv-[a-f0-9]{12}",project))
    services=config["services"]
    check(not services["db"].get("ports") and services["db"]["environment"]["POSTGRES_DB"]=="nexa_day7_android_disposable")
    for name in ("app","replica"):
        env=services[name]["environment"]
        check(all(env[k]=="true" for k in ("NEXA_PACKAGE2_ACCOUNTS_ENABLED","NEXA_PACKAGE2_ISOLATED")))
    docker=["docker","compose","-f",str(cfg)]
    check(run("docker","context","inspect","--format","{{.Endpoints.docker.Host}}").startswith((b"npipe:",b"unix:")))
    import os
    check(not any(os.getenv(k) for k in ["DOCKER_HOST","ADB_SERVER_SOCKET","ANDROID_ADB_SERVER_ADDRESS"]))
    credentials=json.loads((root/"accounts.json").read_text())
    phones=[f"+1202555015{i}" for i in (1,2,3)]
    check(list(credentials)==phones)
    old,new=phones[0 if mixed else 2],"+12025550158"
    check(sql("select string_agg(phone_e164,',' order by phone_e164) from nexa_auth_candidate.accounts") == ','.join(phones))
    check(sql("select count(*) from nexa_auth_candidate.accounts")=="3")
    actor=str(uuid.UUID(sql(f"select user_id from nexa_auth_candidate.accounts where phone_e164='{old}' and enabled")))

def arm(purpose):
    check(purpose in ("RESET","PHONE"))
    check(sql(f"select count(*) from p2_account_challenge where actor='{actor}' and purpose='{purpose}' and expires_at>clock_timestamp()")=="0")
    return int(sql("select floor(extract(epoch from clock_timestamp())*1000000)::bigint"))

def proof(purpose,since,sid=None,wait=12):
    check(purpose in ("RESET","PHONE") and type(since)==int)
    check((purpose=="RESET")== (sid is None))
    scope="c.session_id is null" if sid is None else f"""c.session_id='{uuid.UUID(sid)}' and exists(
         select from nexa_auth_candidate.sessions s where s.id=c.session_id and s.user_id=c.actor
         and s.revoked_at is null and s.absolute_expires_at>clock_timestamp())"""
    deadline=time.monotonic()+wait
    while True:
        row=sql(f"""select encode(d.digest,'hex')||':'||encode(d.sealed,'hex')
            from p2_private_dispatch d join p2_account_challenge c using(digest)
            join nexa_auth_candidate.accounts a on a.user_id=c.actor and a.enabled
            where a.phone_e164='{old}' and c.actor='{actor}' and c.purpose='{purpose}'
            and extract(epoch from c.created_at)*1000000>={since}
            and c.created_at<=clock_timestamp() and c.expires_at>clock_timestamp() and {scope}""")
        if row:break
        if time.monotonic()>=deadline:raise TimeoutError()
        time.sleep(.2)
    digest,body=map(bytes.fromhex,row.split(":"))
    clear=AESGCM((root/"dispatch-key").read_bytes()).decrypt(body[:12],body[12:],digest)
    address,intent,code=clear.decode("ascii").split(" ")
    check(intent==purpose and address==(old if purpose=="RESET" else new))
    check(re.fullmatch("[A-Za-z0-9_-]{43}",code) and hashlib.sha256(code.encode()).digest()==digest)
    return code

def android(serial,package,apk,purpose):
    check(re.fullmatch("emulator-[0-9]{4,5}",serial) and package in ("com.nexa.chat","com.nexa.chat.deviceb"))
    adb=["adb","-s",serial,"shell","-T"]
    check(run(*adb,"getprop ro.kernel.qemu").strip()==b"1")
    installed=run(*adb,"pm path "+package).decode().strip().removeprefix("package:")
    check(re.fullmatch(r"/data/app/[-A-Za-z0-9_/+=.~]+/base\.apk",installed))
    check(run(*adb,"sha256sum "+shlex.quote(installed)).decode().split()[0]==hashlib.sha256(Path(apk).read_bytes()).hexdigest())
    def private(cmd,data=None):
        return run(*adb,"run-as "+package+" sh -c "+shlex.quote(cmd),data=data)
    path="files/tv3-"+purpose
    check(purpose in ("RESET","PHONE"))
    metadata=private("test -p "+path+" && test ! -L "+path+" && cat "+path+".json")
    scope=json.loads(metadata)
    check(scope["actor"]==actor and scope["purpose"]==purpose)
    sid=scope.get("sessionId")
    check((purpose=="RESET")== (sid is None))
    since=arm(purpose)
    print("ARMED",flush=True)
    value=proof(purpose,since,sid,90)
    check(private("cat "+path+".json")==metadata)
    # Open first, then inspect the open fd before any proof bytes can be written.
    # Android shell timeout also covers blocking FIFO open when the reader exits.
    send="umask 077; test -p "+path+" && test ! -L "+path+" || exit 1; exec 3>>"+path+"; test -p /proc/self/fd/3 && cat >&3"
    check(private("timeout 5 sh -c "+shlex.quote(send),value.encode())==b"")
    print("Private FIFO write completed. Android consumption pending.")

def denied(*args):
    try:proof(*args,wait=0)
    except TimeoutError:return
    raise AssertionError()

def accept(retirement_only=False,grouped=False,reverse=False,direct=None):
    global step
    from types import SimpleNamespace
    import websocket
    sys.path.insert(0,str(Path("backend/staging").resolve()))
    from verify import Probe
    one,two=[Probe(SimpleNamespace(origin="https://127.0.0.1:"+str(port),ca=str(root/"ca.pem"),connect=None,project="")) for port in (36444,36445)]
    api="/api/v1/"
    pw=secrets.token_urlsafe(30)
    values=list(credentials.values())+[pw]
    def login(number,password,status=200):
        data=two.request("POST",api+"auth/login",status,body={"phoneE164":number,"password":password})
        if status==200:values.extend([data["accessToken"],data["refreshToken"]])
        return data
    if reverse:one,two=two,one
    subscribed=set()
    owned=[]
    generations=[]
    def observe(user,node):
        check(one.request("GET",api+"users/me",200,user)["id"]==actor)
        ws=websocket.create_connection("wss://"+node.origin.netloc+"/realtime",socket=node.tls(),timeout=16,
              subprotocols=["nexa.premium.v1"],suppress_origin=True,header={"Authorization":"Bearer "+user})
        gen=node.frame(ws,"connection.ready")["connectionGeneration"]
        if direct:
            node.request("POST","/realtime/subscriptions",201,user,dict(conversationId=direct),{"X-Realtime-Connection":gen,"X-Nexa-Retirement":"1"})
            generations.append((node,gen))
            print("DIRECT subscribed",node.origin.port)
        if user in subscribed:
            group=node.request("POST","/api/v1/groups",201,user,dict(name="Retirement",inviteeUserIds=[]),{"Idempotency-Key":str(uuid.uuid4())})
            room=group["group"]["conversation"]["id"]
            node.request("POST","/realtime/subscriptions",201,user,dict(conversationId=room),{"X-Realtime-Connection":gen,"X-Nexa-Retirement":"1"})
            owned.append(room)
            print("GROUP subscribed",node.origin.port)
        return ws,one.request("POST",api+"identity-codes",200,user)["opaque"]
    def retired(user,witness,deadline=None):
        nonlocal one
        ws,opaque=witness
        one.request("GET",api+"users/me",401,user)
        check(sql(f"select count(*) from nexa_auth_candidate.sessions where user_id='{actor}' and revoked_at is null")=="0")
        check(sql("select retired_at is not null from p2_identity_codes where digest=decode('"+hashlib.sha256(opaque.encode()).hexdigest()+"','hex')")=="t")
        # The preconnected TLS socket retains its own HTTP timeout.
        budget=32 if deadline is None else deadline-time.monotonic()
        check(budget>0)
        ws.settimeout(budget)
        ws.sock.settimeout(budget)
        opcode,data=ws.recv_data()
        print("observed",opcode,int.from_bytes(data[:2],"big") if opcode==8 else None)
        check(opcode==websocket.ABNF.OPCODE_CLOSE and int.from_bytes(data[:2],"big")==1008)
        if deadline is not None:
            elapsed=time.monotonic()-deadline+12.5
            print("PHONE close 1008 observed ms",round(elapsed*1000))
            check(elapsed<=12.5)
        ws.close()
    step="expiry"
    def request():one.request("POST",api+"auth/recovery/request",202,body=dict(phone=old))
    if not retirement_only:
        since=arm("RESET")
        request()
        expired=proof("RESET",since)
        values.append(expired)
        check(sql(f"update p2_account_challenge set expires_at=clock_timestamp()-interval '1 second' where actor='{actor}' and purpose='RESET' returning 1")=="1")
        denied("RESET",since)
        two.request("POST",api+"auth/recovery/reset",400,body=dict(token=expired,password=pw))
        end=time.monotonic()+24
        while sql("select count(*) from p2_recovery_intake")!="0":
            check(time.monotonic()<end)
            time.sleep(.3)
    step="reset"
    user=login(old,credentials[old])["accessToken"]
    witness=observe(user,two)
    since=arm("RESET")
    request()
    code=proof("RESET",since)
    values.append(code)
    two.request("POST",api+"auth/recovery/reset",204,body=dict(token=code,password=pw))
    denied("RESET",since)
    two.request("POST",api+"auth/recovery/reset",400,body=dict(token=code,password=secrets.token_urlsafe(30)))
    step="reset retirement"
    retired(user,witness)
    login(old,credentials[old],401)
    step="phone"
    current=login(old,pw)
    user=current["accessToken"]
    if grouped:subscribed.add(user)
    witness=observe(user,two)
    peer=login(old,pw)["accessToken"]
    if grouped and not direct:subscribed.add(peer)
    local=observe(peer,one)
    since=arm("PHONE")
    one.request("POST",api+"users/me/phone/request",202,user,dict(phone=new,password=pw))
    denied("PHONE",since,str(uuid.uuid4()))
    code=proof("PHONE",since,current["sessionId"])
    values.append(code)
    two.request("POST",api+"users/me/phone/confirm",204,user,dict(phone=new,token=code))
    deadline=time.monotonic()+12.5
    denied("PHONE",since,current["sessionId"])
    step="phone retirement"
    retired(user,witness,deadline)
    retired(peer,local,deadline)
    login(old,pw,401)
    user=login(new,pw)["accessToken"]
    check(one.request("GET",api+"users/me",200,user)["id"]==actor)
    if direct:
        one.request("POST",api+"auth/refresh",401,body={"refreshToken":current["refreshToken"]})
        for node,gen in generations:
            node.request("POST","/realtime/subscriptions",404,user,dict(conversationId=direct),{"X-Realtime-Connection":gen,"X-Nexa-Retirement":"1"})
        try:
            stale=websocket.create_connection("wss://"+two.origin.netloc+"/realtime",socket=two.tls(),timeout=8,
                  subprotocols=["nexa.premium.v1"],suppress_origin=True,header={"Authorization":"Bearer "+current["accessToken"]})
        except websocket.WebSocketBadStatusException as exc:
            check(exc.status_code==401)
        else:
            stale.close()
            raise AssertionError()
        print("PASS old refresh, generations and WSS reconnect denied")
    # Grace intentionally rejects active group owners. Release only our probe groups
    # through the authenticated API after both old sockets have been observed closed.
    for room in owned:
        rows=one.request("GET",api+"inbox?filter=GROUP",200,user)["items"]
        period=next(row["membershipPeriod"] for row in rows if row["conversationId"]==room)
        one.request("PUT",api+"groups/"+room+"/disband/"+str(uuid.uuid4()),204,user,
                    headers={"X-Membership-Period":period})
    step="grace"
    scope=dict(one=one,two=two,api=api,user=user,pw=pw,new=new,sql=sql,ids=[None,None,actor],secrets=secrets,uuid4=uuid.uuid4)
    suffix=Path(__file__).with_name("lifecycle.py").read_text().split("op=str(uuid4())")[1]
    exec("op=str(uuid4())"+suffix,scope)
    step="log scan"
    logs=run(*docker,"logs","--no-color","app","replica","legacy")
    check(not any(value.encode() in logs for value in values))
    print("PASS", "natural retirement" if retirement_only else "expiry", "reset replay wrong session change phone UUID old login rejection QR sessions WSS and JVM secret scan")

if __name__=="__main__":
    step="isolated binding"
    try:
        check(__debug__)
        mixed=sys.argv[2:]==["mixed"]
        bind(mixed)
        if mixed:
            env={"__name__":"__main__"}
            exec(Path("docs/architecture/tv3/final-runtime/runtime/serving_probe.py").read_text().split("first=row(legacy)")[0],env)
            accept(True,True,direct=env["cid"])
        elif sys.argv[2:]==["accept"]:accept()
        elif sys.argv[2:]==["retirement"]:accept(True)
        elif sys.argv[2:] in (["group"],["group-reverse"]):accept(True,True,sys.argv[2]=="group-reverse")
        elif sys.argv[2]=="android":android(*sys.argv[3:])
        else:raise ValueError()
    except Exception as exc:
        print("FAIL",step,type(exc).__name__)
        sys.exit(1)
