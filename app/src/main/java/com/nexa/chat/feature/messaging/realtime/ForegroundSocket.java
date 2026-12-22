package com.nexa.chat.feature.messaging.realtime;

import android.os.*;
import android.widget.LinearLayout;
import androidx.appcompat.app.AppCompatActivity;
import androidx.lifecycle.*;
import com.google.gson.*;
import com.nexa.chat.feature.auth.session.ForegroundAuthSession;
import com.nexa.chat.feature.calling.*;
import com.nexa.chat.feature.messaging.advanced.ChatAdmission;
import com.nexa.chat.feature.messaging.inbox.*;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Scope;
import com.nexa.chat.ui.CallPanel;
import java.io.IOException;
import java.util.*;
import java.lang.ref.WeakReference;
import okhttp3.*;

/** Single foreground lease for one verified Android login. Room owners borrow the live connection. */
public final class ForegroundSocket extends ViewModel implements DefaultLifecycleObserver {
    private static WeakReference<ForegroundSocket> instance = new WeakReference<>(null);
    private final Handler main = new Handler(Looper.getMainLooper());
    private AppCompatActivity activity;
    private ForegroundAuthSession auth;
    private Scope scope;
    private OkHttpClient http;
    private HttpUrl origin;
    private WebSocket socket;
    private WebSocketListener room;
    private UUID roomId, generation;
    private String ready;
    private Response handshake;
    private boolean resumed, approved;
    private int discovery, retries;
    private final Set<UUID> seen = new HashSet<>();
    private final Set<UUID> retired = new HashSet<>();
    private Ring ring;
    private SessionAlerts alerts;
    private Runnable invalidateInbox;
    private final Runnable deliver = () -> {
        if (current() && resumed && room==null && invalidateInbox != null) invalidateInbox.run();
    };
    private final Runnable expire = () -> {
        if (!resumed && room == null) drop();
    };
    public void observeInbox(Runnable refresh) {
        invalidateInbox = refresh;
        alerts.observe(deliver);
    }
    public PremiumInboxState.Summary consume(String action) {
        return alerts == null ? null : alerts.consume(action);
    }
    private void changed() {
        if (alerts != null) alerts.changed();
        main.removeCallbacks(deliver);
        main.postDelayed(deliver,250);
    }
    private long clockBase, clockStart;

    public static ForegroundSocket attach(AppCompatActivity host, ForegroundAuthSession owner,
                                           Scope verified, HttpUrl url, OkHttpClient template) {
        ForegroundSocket h = new ViewModelProvider(host).get(ForegroundSocket.class);
        ForegroundSocket prior = instance.get();
        if (prior != null && prior != h) prior.shutdown();
        if (h.auth != owner || !verified.equals(h.scope)) {
            h.shutdown();
            h.scope=verified;
            h.auth=owner;
            h.origin=url;
            h.http=owner.scopedHttpClient(template,verified.account(),verified.epoch()).newBuilder()
                    .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false).build();
        }
        h.activity=host;
        if(h.alerts==null)h.alerts=new SessionAlerts(host,verified,h.http,url,h::current);
        instance=new WeakReference<>(h);
        host.getLifecycle().addObserver(h);
        return h;
    }

    private boolean current() {
        return auth!=null && auth.serverSessionId(scope.account(),scope.epoch()).filter(scope.sessionId()::equals).isPresent();
    }

    public void detach(AppCompatActivity host,boolean rotation) {
        if(activity!=host)return;
        invalidateInbox=null;
        if(alerts!=null)alerts.foreground(false);
        host.getLifecycle().removeObserver(this);
        activity=null;
        resumed=false;
        if (!rotation) shutdown();
        else if (ring!=null) ring.unmount();
    }
    @Override protected void onCleared(){shutdown();}
    private void shutdown(){
        discovery++;
        if(alerts!=null)alerts.close();
        alerts=null;
        invalidateInbox=null;
        main.removeCallbacksAndMessages(null);
        drop();
        approved=false;
        retries=0;
        auth=null;
        if(activity!=null)activity.getLifecycle().removeObserver(this);
        activity=null;
        if(instance.get()==this)instance.clear();
    }
    @Override public void onResume(LifecycleOwner owner){
        if(activity!=owner)return;
        resumed=true;
        main.removeCallbacks(expire);
        if(alerts!=null){alerts.foreground(true);alerts.stopCall();alerts.changed();}
        if(ring!=null && ring.pending!=null) {
            var chat=ring.pending;
            ring.pending=null;
            if(ring.valid()&&ring.n.remaining(now())>0)ring.subscribe(chat);
            else ring.close();
        }
        if(ring!=null && ring.controller!=null && ring.panel==null)ring.mount();
        idle();
    }
    @Override public void onPause(LifecycleOwner owner){if(activity==owner)resumed=false;}
    @Override public void onStop(LifecycleOwner owner){
        if(activity==owner && alerts!=null)alerts.foreground(false);
        if(activity==owner && room==null && !activity.isChangingConfigurations()){
            // Only a short handover for an already-open transport. Never reconnect while stopped.
            main.removeCallbacks(expire);
            main.postDelayed(expire,30000);
        }
    }
    private void idle(){
        if(!resumed || !current() || socket!=null || room!=null)return;
        if(!approved){
            int ticket=++discovery;
            var client=http;
            var url=origin.resolve("/api/v1/capabilities");
            client.dispatcher().executorService().execute(()->{
                try{
                    if(!PremiumInboxWire.capabilities(get(client,url)).premiumWss)return;
                    main.post(()->{
                        if(ticket==discovery && current()){approved=true;idle();}
                    });
                }catch(IOException|RuntimeException unavailable){ /* No verified capability. */ }
            });
            return;
        }
        open(http,new Request.Builder().url(origin.resolve("/realtime"))
                .header("Sec-WebSocket-Protocol","nexa.premium.v1").build());
    }
    private static String get(OkHttpClient client,HttpUrl url) throws IOException {
        var request = new Request.Builder().url(url);
        if (com.nexa.chat.BuildConfig.STAGE_PEER_AVATAR && url.encodedPath().startsWith("/api/v1/conversations/"))
            request.header("X-Nexa-Peer-Avatar","1").header("Cache-Control","no-store");
        try(Response response=client.newCall(request.build()).execute()){
            if(response.code()!=200||response.body()==null)throw new IOException();
            return response.body().string();
        }
    }
    static WebSocket acquire(UUID account,UUID epoch,UUID direct,OkHttpClient client,Request request,WebSocketListener listener){
        var h=instance.get();
        if(h==null) return client.newWebSocket(request,listener);
        if(!h.scope.account().equals(account)||!h.scope.epoch().equals(epoch))
            throw new IllegalStateException("Retired realtime scope");
        if(!h.current() || !h.origin.resolve("/realtime").equals(request.url()))throw new IllegalStateException();
        if(h.room!=null)throw new IllegalStateException("Realtime lease already held");
        boolean premium="nexa.premium.v1".equals(request.header("Sec-WebSocket-Protocol"));
        if(h.ring!=null && (h.ring.n.conversation.equals(direct)||!premium)){
            if(h.ring.occupied())throw new IllegalStateException("Incoming call owns the subscription");
            h.drop();
        } else if(!premium)h.drop();
        h.room=listener;
        h.roomId=direct;
        if(h.alerts!=null)h.alerts.room(direct);
        if(h.socket==null)h.open(client,request);
        else {
            WebSocket live=h.socket;
            var response=h.handshake;
            var first=h.ready;
            if(response!=null)listener.onOpen(live,response);
            if(first!=null)listener.onMessage(live,first);
        }
        return h.socket;
    }
    static void release(WebSocket ws){
        var h=instance.get();
        if(h==null || h.socket!=ws){ws.cancel();return;}
        h.drop();
        h.main.post(h::idle);
    }
    private void drop(){
        var previous=socket;
        socket=null;
        if(ring!=null)ring.close();
        if(alerts!=null)alerts.room(null);
        room=null;roomId=null;generation=null;ready=null;handshake=null;
        seen.clear();retired.clear();
        if(previous!=null)previous.cancel();
    }
    private void failed(WebSocket ws,Throwable error){
        if(ws!=socket)return;
        var sink=room;
        drop();
        if(sink!=null)sink.onFailure(ws,error,null);
        if(retries++<3)main.postDelayed(this::idle,1000L<<retries);
    }
    private void open(OkHttpClient client,Request request){
        clockStart=SystemClock.elapsedRealtime();
        socket=client.newWebSocket(request,new WebSocketListener(){
            @Override public void onOpen(WebSocket ws,Response response){
                main.post(()->{
                    if(ws!=socket)return;
                    if(!current()){drop();return;}
                    if(!PremiumEvents.negotiated(response) && room==null){failed(ws,new IOException());return;}
                    var date=response.headers().getDate("Date");
                    clockBase=date==null?0:date.getTime()+1000;
                    handshake=response.newBuilder().request(request).body(null).build();
                    if(room!=null)room.onOpen(ws,response);
                });
            }
            @Override public void onMessage(WebSocket ws,String text){
                main.post(()->{
                    if(ws!=socket)return;
                    if(!current()){drop();return;}
                    try{
                        var o=JsonParser.parseString(text).getAsJsonObject();
                        String type=o.has("type")?o.get("type").getAsString():"";
                        if("connection.ready".equals(type)){
                            if(generation!=null || !scope.account().toString().equals(o.get("authenticatedUserId").getAsString())){
                                failed(ws,new IOException());return;
                            }
                            generation=UUID.fromString(o.get("connectionGeneration").getAsString());
                            ready=text;
                            if(alerts!=null)alerts.changed();
                            main.removeCallbacks(deliver);
                            main.postDelayed(deliver,250);
                            retries=0;
                        }
                        if(generation!=null && handshake!=null && PremiumEvents.negotiated(handshake)
                                && o.has("kind") && o.get("kind").isJsonPrimitive()){
                            String kind=o.get("kind").getAsString();
                            if("SUMMARY_CHANGED".equals(kind)||"READ_ADVANCED".equals(kind))changed();
                        }
                        // TV2 hints only invalidate. TV1 owns the paginated, scoped REST read.
                        if ("message.incoming".equals(type)) {
                            if (handshake != null && PremiumEvents.negotiated(handshake)
                                    && IncomingMessages.hint(o, generation, scope.account()) != null) {
                                if (alerts != null) alerts.changed();
                                if (room != null) room.onMessage(ws, text);
                            }
                            return;
                        }
                        if("call.incoming".equals(type)){
                            if (!com.nexa.chat.BuildConfig.STAGE_CALLING) return;
                            var event=new IncomingNotice(o);
                            if(!event.generation.equals(generation)||handshake==null||!PremiumEvents.negotiated(handshake))return;
                            if(!event.conversation.equals(roomId)){incoming(event,text);return;}
                        }
                        if(ring!=null && ring.handle(o,type,text))return;
                        if(room!=null)room.onMessage(ws,text);
                    }catch(RuntimeException invalid){failed(ws,invalid);}
                });
            }
            @Override public void onFailure(WebSocket ws,Throwable error,Response r){main.post(()->failed(ws,error));}
            @Override public void onClosing(WebSocket ws,int code,String reason){main.post(()->failed(ws,new IOException()));}
        });
    }
    private long now(){return clockBase==0?Long.MAX_VALUE:clockBase+SystemClock.elapsedRealtime()-clockStart;}
    private void incoming(IncomingNotice n,String raw){
        if(handshake==null||!PremiumEvents.negotiated(handshake)||!n.generation.equals(generation)
                ||n.sender.equals(scope.account())||seen.size()>=1024||!seen.add(n.event))return;
        if(n.cancel){
            retired.add(n.call);
            if(ring!=null && ring.n.call.equals(n.call) && ring.n.authority.equals(n.authority)
                    && ring.n.sender.equals(n.sender) && ring.n.conversation.equals(n.conversation)){
                if(ring.calls!=null && ring.bound)ring.calls.frame(raw);
                else ring.close();
            }
            return;
        }
        if(retired.contains(n.call)||n.remaining(now())==0||activity==null)return;
        if(new ViewModelProvider(activity).get(CallLifecycleCoordinator.class).session()!=null)return;
        if(ring!=null){
            if(ring.n.call.equals(n.call)||ring.occupied())return;
            ring.close();
        }
        ring=new Ring(n,raw);
        ring.start();
    }

    private final class Ring {
        final IncomingNotice n;
        final String raw;
        final WebSocket ws=socket;
        final OkHttpClient client=http;
        final Scope owner=scope;
        final HttpUrl base=origin;
        ConversationCalls calls;
        CallController controller;
        CallPanel panel;
        ChatAdmission pending;
        UUID sub;
        boolean bound;
        Ring(IncomingNotice n,String raw){this.n=n;this.raw=raw;}
        boolean valid(){return ring==this && ws==socket && owner.equals(scope) && current() && n.generation.equals(generation);}
        boolean occupied(){
            return activity!=null && new ViewModelProvider(activity).get(CallLifecycleCoordinator.class).session()!=null;
        }
        void start(){
            main.postDelayed(()->{if(valid()&&!bound)close();},n.remaining(now()));
            client.dispatcher().executorService().execute(()->{
                try{
                    var dto=new DirectAdmissionHttp(get(client,base.resolve("/api/v1/conversations/"+n.conversation)),n.sender);
                    if(!dto.id.equals(n.conversation)||!dto.authority.equals(n.authority))throw new IOException();
                    var chat=CallDiscovery.resolve(client,base,dto,owner);
                    if(chat==null)throw new IOException();
                    main.post(()->{
                        if(!valid()||n.remaining(now())==0){close();return;}
                        if(resumed)subscribe(chat);
                        else {
                            pending=chat;
                            if(alerts!=null)alerts.incoming(n.call,n.remaining(now()));
                        }
                    });
                }catch(IOException|RuntimeException denied){main.post(this::close);}
            });
        }
        void subscribe(ChatAdmission chat){
            var body=new JsonObject();
            body.addProperty("conversationId",n.conversation.toString());
            Request req=new Request.Builder().url(base.resolve("/realtime/subscriptions"))
                    .header("X-Realtime-Connection",generation.toString()).header("X-Nexa-Retirement","1")
                    .post(RequestBody.create(body.toString(),MediaType.get("application/json"))).build();
            long start=SystemClock.elapsedRealtime();
            client.newCall(req).enqueue(new Callback(){
                public void onFailure(Call call,IOException e){main.post(Ring.this::close);}
                public void onResponse(Call call,Response response){
                    try(Response r=response){
                        if(r.code()!=201||r.body()==null)throw new IOException();
                        var d=JsonParser.parseString(r.body().string()).getAsJsonObject();
                        if(!n.generation.toString().equals(d.get("connectionGeneration").getAsString()))throw new IOException();
                        UUID subscription=UUID.fromString(d.get("subscriptionId").getAsString());
                        var date=r.headers().getDate("Date");
                        if(date==null)throw new IOException();
                        main.post(()->bind(chat,subscription,date.getTime()+1000,start));
                    }catch(IOException|RuntimeException denied){main.post(Ring.this::close);}
                }
            });
        }
        void bind(ChatAdmission chat,UUID subscription,long date,long start){
            if(!valid()||!resumed||n.remaining(now())==0){close();return;}
            sub=subscription;
            calls=CallProvider.create(n.sender);
            if(calls==null){close();return;}
            controller=new CallController(this::valid,a->valid()&&a.chat==chat&&a.participants.contains(n.sender),calls,auth);
            calls.attach(activity.getApplicationContext(),controller);
            mount();
            calls.connected(chat,n.generation,sub,client,base,this::valid,ws::send,
                    ()->date+SystemClock.elapsedRealtime()-start);
        }
        void mount(){
            panel=new CallPanel(activity,new LinearLayout(activity),controller.bind(activity,null));
        }
        void unmount(){if(panel!=null)panel.close();panel=null;}
        boolean handle(JsonObject o,String type,String frame){
            if(!valid()||sub==null)return false;
            if(o.has("subscriptionId")&&sub.toString().equals(o.get("subscriptionId").getAsString())){
                if("subscription.retired".equals(type)){close();return true;}
                if(type.startsWith("call.")){
                    calls.frame(frame);
                    if(type.equals("call.ready")&&!bound&&n.remaining(now())>0){
                        bound=true;
                        calls.frame(raw);
                    }
                }
                return true;
            }
            if(type.startsWith("call.") && (o.has("callId")&&n.call.toString().equals(o.get("callId").getAsString())
                    || o.has("conversationId")&&n.conversation.toString().equals(o.get("conversationId").getAsString()))){
                calls.frame(frame);return true;
            }
            return false;
        }
        void close(){
            if(ring!=this)return;
            retired.add(n.call);
            ring=null;
            if(alerts!=null)alerts.stopCall();
            unmount();
            if(controller!=null)controller.close();
            if(calls!=null)calls.disconnected(false);
        }
    }
}
