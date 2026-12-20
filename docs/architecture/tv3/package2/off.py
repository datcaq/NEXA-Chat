from pathlib import Path
src=Path("docs/architecture/tv3/final-runtime/runtime/serving_probe.py").read_text()
exec(src.split("def transmit():")[0])
for node in (one,two):
    node.request("GET","/api/v1/message-requests?direction=INCOMING",404,a)
    for url in ("/api/v1/users/me/phone/request","/api/v1/users/me/deletion-requests","/api/v1/auth/recovery/request"):
        node.request("POST",url,404,a,{})
    node.request("GET","/api/v1/calls",404,a)
    print("PASS gated modules absent",node.origin.port)
