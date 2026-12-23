"""Private stack only. Issue leases through two authenticated connections."""
from pathlib import Path
exec(Path(__file__).with_name('relay.py').read_text().split('for x,y in [(A,B)')[0])
assert config['services']['turn']['ports']==['127.0.0.1:3478:3478/udp','127.0.0.1:5349:5349/tcp']
assert config['services']['app']['environment']['NEXA_PACKAGE2_ISOLATED']=='true'
key=str(uuid4())
A.op("INVITE",key)
B.receive("INVITE",key)
B.op("ACCEPT",key)
A.receive("ACCEPT",key)
leases=[]
try:
    for side in (A,B):
        item=side.node.request("POST","/api/v1/calls/"+key+"/turn-lease",200,side.user,{},
                {"X-Realtime-Connection":side.scope["connectionGeneration"],"X-Direct-Authority":side.scope["authorityId"],"X-Conversation-Id":cid})
        assert item['turns']=='turns:10.0.2.2:5349' and item['stun']=='stun:10.0.2.2:3478'
        assert 0<item['expires']-item['issued']<=90000
        leases.append(item)
        side.lease(key,404)
        side.lease(key,404,c)
    print('PASS cross-replica leases, throttle, C denied')
    docker("restart","turn")
    import socket,ssl
    tls=ssl.create_default_context(cafile=str(root/"ca.pem"))
    end=time.monotonic()+15
    while True:
        try:
            with socket.create_connection(("127.0.0.1",5349),timeout=3) as sock:
                with tls.wrap_socket(sock,server_hostname="10.0.2.2"):
                    print("PASS restart and Android emulator SAN validation")
            break
        except ssl.SSLCertVerificationError:raise
        except OSError:
            if time.monotonic()>=end:raise
            time.sleep(.25)
    subprocess.run(['docker','run','--rm','--network',project+'_relay','-i',
        '-v',str(root/'ca.pem')+':/ca.pem:ro','-v',str(Path(__file__).with_name("turn_client.py").resolve())+':/client.py:ro',
        '-v',str(Path(sys.argv[2]).resolve(strict=True))+':/deps:ro','-e','PYTHONPATH=/deps','-e','SSL_CERT_FILE=/ca.pem',
        'python:3.12-slim','python','-u','/client.py'],input=json.dumps(leases).encode(),check=True,timeout=180)
    A.op("HANGUP",key)
    B.receive("HANGUP",key)
    A.lease(key,404)
    print('PASS terminal lease denied')
finally:
    A.ws.close()
    B.ws.close()
