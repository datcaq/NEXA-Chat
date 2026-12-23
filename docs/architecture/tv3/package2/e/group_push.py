"""Authenticated GROUP push/refetch on two private replicas, with no call payload in WSS."""
from pathlib import Path
import websocket,contextlib
exec(Path(__file__).with_name("automatic.py").read_text().split("invite=dict")[0])
def watch(node,user,code=201):
    ws=websocket.create_connection("wss://"+node.origin.netloc+"/realtime",socket=node.tls(),
        timeout=12,subprotocols=["nexa.premium.v1"],suppress_origin=True,header={"Authorization":"Bearer "+user})
    assert ws.getsubprotocol()=="nexa.premium.v1"
    gen=node.frame(ws,"connection.ready")["connectionGeneration"]
    node.request("POST","/realtime/subscriptions",code,user,{"conversationId":gid},
                 {"X-Realtime-Connection":gen,"X-Nexa-Retirement":"1"})
    return ws

def change(node,user,h,action,call=None,operation=None):
    return node.request("POST",path,200,user,dict(operationId=operation or str(uuid4()),callId=call,
        action=action,mode="VOICE"),h)

seen=set()
def notice(ws,h):
    event=json.loads(ws.recv())
    assert event["kind"]=="SUMMARY_CHANGED" and event["payload"]=={}
    assert event["conversationId"]==gid and event["conversationType"]=="GROUP"
    assert event["lineage"]==h["X-Membership-Period"] and event["visibilityRevision"]==h["X-Visibility-Revision"]
    assert event["eventId"] not in seen
    assert set(event)=={"kind","eventId","conversationType","conversationId","lineage","visibilityRevision","revision","payload"}
    seen.add(event["eventId"])

with contextlib.closing(watch(two,b)) as viewer, contextlib.closing(watch(one,a)) as owner_socket:
    with contextlib.closing(watch(two,c,404)) as outsider:
        operation=str(uuid4())
        first=change(one,a,ha,"INVITE",operation=operation)
        notice(viewer,hb)
        notice(owner_socket,ha)
        assert two.request("GET",path,200,b,headers=hb)==dict(first,mode="VOICE")
        assert change(two,a,ha,"INVITE",operation=operation)==first
        call=first["callId"]
        two.request("POST",path+"/"+call+"/admission",404,b,headers=hb)
        two.request("GET",path,404,c,headers=hb)
        for stream in (outsider,viewer):
            stream.settimeout(2)
            try:
                stream.recv()
                raise AssertionError("unexpected frame after retry or failed subscription")
            except websocket.WebSocketTimeoutException:
                pass
            finally:
                stream.settimeout(12)
        print("PASS scoped invitation push, no duplicate, outsider denied, no pre-JOIN lease")
        joined=change(two,b,hb,"JOIN",call)
        notice(owner_socket,ha)
        notice(viewer,hb)
        assert one.request("GET",path,200,a,headers=ha)==dict(joined,mode="VOICE")
        change(one,a,ha,"HANGUP",call)
        notice(viewer,hb)
        notice(owner_socket,ha)
        two.request("GET",path,404,b,headers=hb)
        print("PASS cross-node JOIN and terminal invalidation")
        one.request("DELETE",room+"/members/"+ids[1]+"/periods/"+hb["X-Membership-Period"],204,a)
        retired=change(one,a,ha,"INVITE")
        notice(owner_socket,ha)
        two.request("GET",path,404,b,headers=hb)
        viewer.settimeout(3)
        try:
            data=viewer.recv()
            assert not data or json.loads(data).get("type")=="subscription.retired"
        except websocket.WebSocketTimeoutException:
            pass
        change(one,a,ha,"CANCEL",retired["callId"])
        print("PASS retired membership denied")
