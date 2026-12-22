package com.nexa.chat.feature.calling;

import com.google.gson.*;
import java.util.*;
import java.nio.charset.StandardCharsets;
import com.nexa.chat.feature.calling.CallSignalingPort.Kind;

/** Isolated Package 2 only. One instance per binding. Serialized by the foreground owner. */
public final class CandidateCalls implements RealtimeCalling.Contract {
    private final UUID generation,subscription;
    private final CallAdmission owner;
    private final Map<UUID,Kind> sent=new HashMap<>();
    private UUID pendingInvite;
    private final Set<UUID> events=new HashSet<>();
    private volatile boolean ready,terminal;
    private volatile long renewal;
    long nextLeaseAt(){return renewal;}
    void inheritDeadline(long deadline){renewal=Math.max(renewal,deadline);}
    private CallHistory.Outcome lastTerminal;
    CallHistory.Outcome terminalHistory() { return lastTerminal; }
    boolean reconciledHistory(){return freshRequested&&ready&&accepted&&!retired&&!terminal&&owner.valid();}
    private volatile boolean retired;
    public void retire(){ retired=true;terminal=true; }
    public synchronized TurnLease lease(okhttp3.OkHttpClient client,okhttp3.HttpUrl origin,
            java.util.function.BooleanSupplier current) throws java.io.IOException {
        long start=android.os.SystemClock.elapsedRealtime();
        require(ready&&!terminal&&owner.valid()&&current.getAsBoolean()&&start>=renewal);
        boolean lab=com.nexa.chat.BuildConfig.DEBUG && (origin.host().equals("127.0.0.1")||origin.host().equals("10.0.2.2"))
                &&(origin.port()==36444||origin.port()==36445);
        require(origin.isHttps() && (lab || com.nexa.chat.BuildConfig.STAGE_CALLING
                && origin.equals(okhttp3.HttpUrl.get(com.nexa.chat.BuildConfig.AUTH_BASE_URL))));
        renewal=start+5000;
        var req=new okhttp3.Request.Builder().url(origin.resolve("/api/v1/calls/"+owner.id+"/turn-lease"))
            .header("X-Realtime-Connection",generation.toString()).header("X-Direct-Authority",owner.chat.lineage.toString())
            .header("X-Conversation-Id",owner.chat.conversation.toString()).post(okhttp3.RequestBody.create(new byte[0],null)).build();
        try(var response=client.newBuilder().followRedirects(false).retryOnConnectionFailure(false).build().newCall(req).execute()){
            long responseAt=android.os.SystemClock.elapsedRealtime();
            if (com.nexa.chat.BuildConfig.DEBUG) android.util.Log.i("P2Lease","port="+origin.port()+" start="+start+" response="+responseAt+" status="+response.code());
            if(response.code()!=200)throw new java.io.IOException("Lease status "+response.code());
            var o=JsonParser.parseString(response.body().string()).getAsJsonObject();
            require(o.size()==6&&o.get("issued").toString().matches("[0-9]{1,16}")&&o.get("expires").toString().matches("[0-9]{1,16}"));
            long issued=o.get("issued").getAsLong(),expires=o.get("expires").getAsLong();
            long date=Objects.requireNonNull(response.headers().getDate("Date")).getTime();
            require(issued<date+1000&&expires>issued&&expires-issued<=90000);
            // Conservative upper bound on server time including HTTP Date truncation and round trip.
            var lease=new TurnLease(owner,start,start+(expires-date-1000),text(o,"stun"),text(o,"turns"),
                text(o,"username"),text(o,"password"));
            require(current.getAsBoolean()&&!terminal);
            lease.requireCurrent(owner,android.os.SystemClock.elapsedRealtime());
            renewal=responseAt+5000;
            return lease;
        }
    }
    private long revision;
    public CandidateCalls(CallAdmission owner,UUID generation,UUID subscription){
        this.owner=owner;this.generation=generation;this.subscription=subscription;
    }
    static void require(boolean ok){if(!ok)throw new IllegalArgumentException("Invalid calling frame");}
    public boolean authorized(CallAdmission a,UUID g,String protocol){
        return !retired && a==owner && a.valid() && a.direct() && generation.equals(g) && "nexa.premium.v1".equals(protocol);
    }
    private JsonObject base(String type){
        require(!retired&&owner.valid());
        JsonObject o=new JsonObject();
        o.addProperty("type",type);
        o.addProperty("connectionGeneration",generation.toString());
        o.addProperty("subscriptionId",subscription.toString());
        o.addProperty("authorityId",owner.chat.lineage.toString());
        o.addProperty("conversationId",owner.chat.conversation.toString());
        return o;
    }
    public String sync(){require(!ready);return base("call.sync").toString();}
    public String freshSync(){
        require(!ready);
        freshRequested=true;
        var o=base("call.sync");o.addProperty("freshNegotiationV1",true);return o.toString();
    }
    public String history(){require(ready);return base("call.history").toString();}
    static String text(JsonObject o,String name){
        require(o.getAsJsonPrimitive(name).isString());
        return o.get(name).getAsString();
    }
    static UUID uuid(JsonObject o,String name){
        String s=text(o,name);UUID id=UUID.fromString(s);require(id.toString().equals(s));return id;
    }
    static void checkPayload(Kind k,String s,IceCandidateQueue.Candidate ice){
        require(k!=Kind.BUSY && k!=Kind.JOIN && k!=Kind.LEAVE);
        require((k==Kind.ICE)==(ice!=null) && (k==Kind.OFFER||k==Kind.ANSWER)==(s!=null));
        require(s==null||!s.isEmpty()&&s.length()<=262144);
    }
    public String encode(UUID g,CallAdmission a,UUID op,Kind k,String s,IceCandidateQueue.Candidate ice){
        require(generation.equals(g)&&a==owner&&ready&&!terminal);
        checkPayload(k,s,ice);
        var o=base("call.signal");
        o.addProperty("callId",a.id.toString());
        o.addProperty("operationId",op.toString());
        o.addProperty("mode",a.video?"VIDEO":"VOICE");
        o.addProperty("kind",k.name());
        o.addProperty("sdp",s);
        JsonObject i=null;
        if(ice!=null){
            i=new JsonObject();i.addProperty("mid",ice.mid);i.addProperty("index",ice.index);i.addProperty("sdp",ice.sdp);
        }
        o.add("ice",i);
        String raw=o.toString();
        require(raw.getBytes(StandardCharsets.UTF_8).length<=16384 && sent.putIfAbsent(op,k)==null);
        if(k==Kind.INVITE)pendingInvite=op;
        if(k==Kind.HANGUP||k==Kind.REJECT||k==Kind.CANCEL)terminal=true;
        return raw;
    }
    private boolean accepted,freshRequested,reconciled;
    private long ringingSince;

    // Only history carries TV3's start time. A delayed INVITE cannot start a new 30 s window.
    boolean needsFreshTime(long upper) {
        return ready && !retired && !terminal && owner.valid() && !owner.outgoing()
                && upper > 0 && ringingSince > upper;
    }

    long remainingRingMillis(long serverNow) {
        if (!ready || retired || terminal || !owner.valid() || owner.outgoing()
                || ringingSince <= 0 || serverNow < ringingSince) return 0;
        return Math.max(0, CallChannel.RING_MS - (serverNow - ringingSince));
    }

    public boolean beginReconciled(DirectCall call){
        if(!freshRequested||reconciled||!ready||!accepted||terminal||retired||!owner.valid()||call.scope!=owner)return false;
        accepted=false;
        reconciled=true;
        return call.beginReconciled(owner);
    }
    public boolean route(String raw,UUID g,CallAdmission a,CallSignalingDispatcher sink){
        require(!retired&&a==owner&&owner.valid()&&generation.equals(g)&&raw.getBytes(StandardCharsets.UTF_8).length<=16384);
        JsonObject o=JsonParser.parseString(raw).getAsJsonObject();
        String type=text(o,"type");
        // TV3 returns a command result, without a peer sender, event ID or revision.
        if(type.equals("call.busy")){
            require(o.size()==4);
            UUID gen=uuid(o,"connectionGeneration"),call=uuid(o,"callId"),op=uuid(o,"operationId");
            if(ready&&!terminal&&g.equals(gen)&&a.id.equals(call)&&op.equals(pendingInvite)
                    &&sink.serverBusy(a)){
                pendingInvite=null;
                terminal=true;
            }
            return true;
        }
        require(g.equals(uuid(o,"connectionGeneration")));
        if(type.equals("call.ready")){
            require(!ready&&o.size()==3&&subscription.equals(uuid(o,"subscriptionId")));
            ready=true;return true;
        }
        require(ready);
        if(type.equals("call.history")){
            lastTerminal=null;
            CallHistory.Outcome result=null;
            require(o.size()==4&&a.chat.conversation.equals(uuid(o,"conversationId")));
            var rows=o.getAsJsonArray("items");require(rows.size()<=50);
            accepted=false;
            ringingSince=0;
            boolean active=false;
            int matches=0;
            for(var item:rows){
                var row=item.getAsJsonObject();uuid(row,"callId");
                require(row.size()==5&&text(row,"mode").matches("VOICE|VIDEO")&&
                    text(row,"state").matches("RINGING|ACCEPTED|CANCELLED|REJECTED|FAILED|ENDED|MISSED"));
                if(owner.id.equals(uuid(row,"callId"))){
                    require(++matches==1);
                    if (!row.get("ended").isJsonNull() && text(row,"mode").equals(owner.video?"VIDEO":"VOICE")
                            && text(row,"state").matches("CANCELLED|REJECTED|FAILED|ENDED|MISSED"))
                        result=CallHistory.Outcome.valueOf(text(row,"state"));
                    boolean current=row.get("ended").isJsonNull()&&text(row,"mode").equals(owner.video?"VIDEO":"VOICE");
                    active=current&&text(row,"state").equals("ACCEPTED");
                    if(current&&text(row,"state").equals("RINGING"))
                        ringingSince=java.time.OffsetDateTime.parse(text(row,"started")).toInstant().toEpochMilli();
                }
                text(row,"started");if(!row.get("ended").isJsonNull())text(row,"ended");
            }
            accepted=active;
            lastTerminal=result;
            return true;
        }
        require(a.id.equals(uuid(o,"callId")));
        UUID op=uuid(o,"operationId");
        require(o.get("revision").toString().matches("[1-9][0-9]*"));
        long rev=Long.parseLong(o.get("revision").toString());
        if(type.equals("call.ack")){
            require(o.size()==5&&sent.containsKey(op));
            if(op.equals(pendingInvite))pendingInvite=null;
            return true;
        }
        if (type.equals("call.incoming")) {
            IncomingNotice notice = new IncomingNotice(o);
            require(!a.outgoing() && notice.scoped(g, notice.sender, a.chat.conversation, a.chat.lineage)
                    && a.participants.contains(notice.sender) && !a.chat.session.account().equals(notice.sender)
                    && notice.video==a.video);
            if (rev<=revision || !events.add(notice.event)) return true;
            require(!terminal);
            revision=rev;
            terminal=notice.cancel;
            return sink.receive(a,notice.sender,new CallSignalingDispatcher.Signal(a.id,a.chat.conversation,
                    a.chat.lineage,op,notice.event,rev,notice.cancel ? Kind.CANCEL : Kind.INVITE,null,null));
        }
        require(type.equals("call.signal")&&o.size()==14&&subscription.equals(uuid(o,"subscriptionId"))
                &&a.chat.conversation.equals(uuid(o,"conversationId"))&&a.chat.lineage.equals(uuid(o,"authorityId"))
                &&text(o,"mode").equals(a.video?"VIDEO":"VOICE"));
        UUID sender=uuid(o,"sender"),event=uuid(o,"eventId");
        require(a.participants.contains(sender)&&!sender.equals(a.chat.session.account()));
        Kind kind=Kind.valueOf(text(o,"kind"));
        String s=o.get("sdp").isJsonNull()?null:text(o,"sdp");
        IceCandidateQueue.Candidate ice=null;
        if(!o.get("ice").isJsonNull()){
            var i=o.getAsJsonObject("ice");
            require(i.size()==3&&i.get("index").toString().matches("0|[1-9][0-9]*"));
            ice=new IceCandidateQueue.Candidate(i.get("mid").isJsonNull()?null:text(i,"mid"),
                    Integer.parseInt(i.get("index").toString()),text(i,"sdp"));
        }
        checkPayload(kind,s,ice);
        if(rev<=revision||!events.add(event))return true;
        require(!terminal);
        revision=rev;
        terminal=kind==Kind.HANGUP||kind==Kind.CANCEL||kind==Kind.REJECT;
        return sink.receive(a,sender,new CallSignalingDispatcher.Signal(a.id,a.chat.conversation,a.chat.lineage,
                op,event,rev,kind,s,ice));
    }
}
