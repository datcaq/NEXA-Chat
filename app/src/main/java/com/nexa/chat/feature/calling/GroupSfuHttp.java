package com.nexa.chat.feature.calling;

import com.google.gson.*;
import com.nexa.chat.feature.messaging.advanced.ChatAdmission;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Type;
import java.io.IOException;
import java.util.UUID;
import java.util.function.Supplier;
import okhttp3.*;

/** One serial worker per authenticated GROUP binding. No SDK or public discovery. */
public final class GroupSfuHttp implements AutoCloseable {
    public enum Action { INVITE, JOIN, LEAVE, HANGUP, CANCEL }
    public enum Mode { VOICE, VIDEO }
    /** Current visibility only. This is neither proof of participation nor a media lease. */
    public static final class Invitation {
        public final UUID call;
        public final String state;
        public final Mode mode;
        public final long revision;
        Invitation(JsonObject o) {
            require(o.size()==4);
            call=id(o,"callId");
            mode=Mode.valueOf(text(o,"mode"));
            state=text(o,"state");
            revision=number(o,"revision");
            require(revision>0 && ("RINGING".equals(state)||"ACCEPTED".equals(state)));
        }
    }
    public static final class Result {
        public final UUID call;
        public final String state;
        public final long revision;
        Result(JsonObject o) {
            require(o.size()==3);
            call=id(o,"callId"); state=text(o,"state"); revision=number(o,"revision");
        }
    }
    public static final class Denied extends IOException {
        public final int status;
        Denied(int status){super("Group call HTTP "+status);this.status=status;}
    }
    public interface Consumer {
        void connect(String url,String token,UUID participant);
    }
    public final class Lease implements AutoCloseable {
        public final UUID room,participant;
        private final long deadline;
        private String token;
        private Lease(UUID call,JsonObject o,long start,long date) {
            require(o.size()==5 && endpoint.equals(text(o,"url")));
            room=id(o,"room"); participant=id(o,"participant");
            require(call.equals(room));
            long ttl=number(o,"expires")-date-1000;
            require(ttl>0 && ttl<=20000);
            deadline=start+ttl;
            token=text(o,"token");
        }
        public synchronized void consume(Consumer consumer){
            check();
            require(token!=null && android.os.SystemClock.elapsedRealtime()<deadline);
            String secret=token;
            token=null;
            consumer.connect(endpoint,secret,participant);
        }
        @Override public synchronized void close(){token=null;}
    }
    private final String endpoint;
    static final String URL="wss://nexa-stage.test:446";
    private final ChatAdmission owner;
    private final Supplier<ChatAdmission> current;
    private final OkHttpClient client;
    private final HttpUrl base;
    private volatile boolean closed;
    private volatile Lease last;
    public GroupSfuHttp(ChatAdmission owner,Supplier<ChatAdmission> current,HttpUrl origin,OkHttpClient authenticated){
        boolean lab=com.nexa.chat.BuildConfig.DEBUG && (origin.host().equals("127.0.0.1")
                ||origin.host().equals("10.0.2.2")) && (origin.port()==36444 || origin.port()==36445);
        require(owner.type==Type.GROUP && origin.isHttps() && (lab || com.nexa.chat.BuildConfig.STAGE_CALLING
                && origin.equals(HttpUrl.get(com.nexa.chat.BuildConfig.AUTH_BASE_URL))));
        endpoint=lab ? URL : com.nexa.chat.BuildConfig.CALL_SFU;
        require(endpoint.startsWith("wss://"));
        this.owner=owner;this.current=current;
        client=authenticated.newBuilder().followRedirects(false).retryOnConnectionFailure(false).build();
        base=origin.resolve("/api/v1/groups/"+owner.conversation+"/calls");
    }
    private static void require(boolean ok){if(!ok)throw new IllegalArgumentException("Invalid SFU binding");}
    private static String text(JsonObject o,String name){
        require(o.getAsJsonPrimitive(name).isString()&&!o.get(name).getAsString().isEmpty());
        return o.get(name).getAsString();
    }
    private static UUID id(JsonObject o,String name){
        String s=text(o,name);UUID id=UUID.fromString(s);require(s.equals(id.toString()));return id;
    }
    private static long number(JsonObject o,String name){
        require(o.get(name).toString().matches("0|[1-9][0-9]{0,18}"));
        return Long.parseLong(o.get(name).getAsString());
    }
    public boolean currentBinding(){return !closed && current.get()==owner;}
    private void check(){
        if(closed||current.get()!=owner){close(); throw new IllegalStateException("Retired GROUP binding");}
    }
    private Response execute(HttpUrl url,RequestBody body)throws IOException{
        check();
        Request.Builder req=new Request.Builder().url(url).header("X-Membership-Period",owner.lineage.toString())
                .header("X-Visibility-Revision",Long.toString(owner.visibility));
        if(body!=null)req.post(body);
        else req.get().cacheControl(CacheControl.FORCE_NETWORK);
        Response response=client.newCall(req.build()).execute();
        if(response.code()!=200){
            response.close();
            if(response.code()==401||response.code()==404&&body!=null)close();
            throw new Denied(response.code());
        }
        return response;
    }
    /** One authenticated GET for this known room. A concealed 404 discloses no reason. */
    public Invitation currentCall() throws IOException {
        try(var response=execute(base,null)){
            var value=new Invitation(JsonParser.parseString(response.body().string()).getAsJsonObject());
            check();
            return value;
        }catch(Denied denied){
            if(denied.status!=404)throw denied;
            drop();
            check();
            return null;
        }
    }
    public Result mutate(Action action,Mode mode,UUID operation,UUID call)throws IOException{
        require((action==Action.INVITE)==(call==null));
        var o=new JsonObject();o.addProperty("action",action.name());o.addProperty("mode",mode.name());
        o.addProperty("operationId",operation.toString());o.addProperty("callId",call==null?null:call.toString());
        try(var response=execute(base,RequestBody.create(o.toString(),MediaType.get("application/json")))){
            Result result=new Result(JsonParser.parseString(response.body().string()).getAsJsonObject());
            check();require(call==null||call.equals(result.call));
            if(action!=Action.INVITE&&action!=Action.JOIN)drop();
            return result;
        }
    }
    public Lease admission(UUID call)throws IOException{
        drop();
        long start=android.os.SystemClock.elapsedRealtime();
        HttpUrl path=base.newBuilder().addPathSegment(call.toString()).addPathSegment("admission").build();
        try(var response=execute(path,RequestBody.create(new byte[0],null))){
            var data=JsonParser.parseString(response.body().string()).getAsJsonObject();
            last=new Lease(call,data,start,response.headers().getDate("Date").getTime());
            check();return last;
        }
    }
    private void drop(){Lease old=last;last=null;if(old!=null)old.close();}
    @Override public void close(){closed=true;drop();}
}
