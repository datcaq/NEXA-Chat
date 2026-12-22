package com.nexa.chat.feature.messaging.v4;

import com.google.gson.*;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Scope;
import java.io.IOException;
import java.time.Instant;
import java.util.UUID;
import java.util.function.Supplier;
import okhttp3.*;

/** Only for the isolated Package 2 candidate, using the session-owned HTTPS client. */
public final class Package2Http implements RequestTransport.Exchange, RequestTransport.Timing, AutoCloseable {
    private final Scope account;
    private final Supplier<Scope> current;
    private final HttpUrl origin;
    private final OkHttpClient client;
    public final RequestTransport requests;
    private volatile boolean retired;
    private Instant serverTime;
    private static final String BASE="/api/v1/message-requests/";
    private static final String QR="/api/v1/identity-codes";

    public Package2Http(Scope account,Supplier<Scope> current,HttpUrl origin,OkHttpClient authenticated){
        if(!origin.isHttps() || !(origin.host().equals("127.0.0.1") || origin.host().equals("10.0.2.2"))
                || origin.port()!=36444 && origin.port()!=36445) throw new IllegalArgumentException();
        this.account=account; this.current=current; this.origin=origin;
        client=authenticated.newBuilder().followRedirects(false).retryOnConnectionFailure(false).build();
        requests=new RequestTransport(account,current,this,this);
    }
    private void check(Scope owner){
        if(retired || !account.equals(owner) || !account.equals(current.get())){
            close();
            throw new IllegalStateException("Retired");
        }
    }
    public void close(){retired=true;requests.close();}
    private static Instant time(Response r,String key){
        String name="X-Request-"+key+"-At";
        if(r.headers(name).size()!=1 || !r.header(name).endsWith("Z")) throw new IllegalArgumentException();
        return Instant.parse(r.header(name));
    }
    private JsonObject run(Scope owner,String method,String path,JsonObject json,UUID period,Instant[] times){
        check(owner);
        if(!path.startsWith("/api/v1/")) throw new IllegalArgumentException();
        RequestBody body=json!=null?RequestBody.create(json.toString(),MediaType.get("application/json")):
                method.equals("POST")||method.equals("PUT")?RequestBody.create(new byte[0],null):null;
        var builder=new Request.Builder().url(origin.resolve(path)).method(method,body);
        if(period!=null) builder.header("X-Membership-Period",period.toString());
        try(Response response=client.newCall(builder.build()).execute()){
            check(owner);
            boolean ticket = path.endsWith("/qr/issue") || path.endsWith("/qr/refresh");
            if(response.code()!=((period!=null && !ticket) || method.equals("DELETE")?204:200)){
                if(response.code()==401) close();
                throw new RequestTransport.Denied(response.code());
            }
            if(response.code()==204) return null;
            JsonObject result=JsonParser.parseString(response.body().string()).getAsJsonObject();
            if(path.startsWith(QR)){
                var date=response.headers().getDate("Date");
                if(date==null || result.get("expiresAt").getAsLong()-date.getTime()>=301000L)
                    throw new IllegalArgumentException();
            }
            if(method.equals("GET") && path.startsWith(BASE)){
                Instant created=time(response,"Created");
                if(!created.plus(RequestTransport.TTL).equals(time(response,"Expires"))) throw new IllegalArgumentException();
                Instant rejected=null;
                if("REJECTED".equals(result.get("status").getAsString())){
                    rejected=time(response,"Rejected");
                    if(rejected.isBefore(created)||!rejected.plus(RequestTransport.COOLDOWN).equals(time(response,"Resend")))
                        throw new IllegalArgumentException();
                }
                if(times!=null){
                    Instant date=java.util.Objects.requireNonNull(response.headers().getDate("Date")).toInstant();
                    if(created.isAfter(date.plusSeconds(1))) throw new IllegalArgumentException();
                    serverTime=date.isBefore(created)?created:date;
                    times[0]=created;times[1]=rejected;
                }
            }
            check(owner);
            return result;
        } catch(IOException e){throw new RequestTransport.Denied(0);}
    }
    private static UUID canonical(String text) {
        UUID id = UUID.fromString(text);
        if (!id.toString().equals(text)) throw new IllegalArgumentException();
        return id;
    }

    private static String qrPath(UUID group, UUID invitation) {
        return "/api/v1/groups/" + java.util.Objects.requireNonNull(group) + "/invitations/"
                + java.util.Objects.requireNonNull(invitation) + "/qr/";
    }

    public static final class Ticket {
        public final UUID opaque;
        public final Instant expires;
        private Ticket(JsonObject o) {
            if (o.size()!=2) throw new IllegalArgumentException();
            opaque=canonical(o.get("opaque").getAsString());
            expires=Instant.parse(o.get("expiresAt").getAsString());
        }
    }

    public Ticket issueGroup(UUID group, UUID period, UUID invitation, UUID operation, UUID previous) {
        var body=new JsonObject();
        body.addProperty("operationId",operation.toString());
        if(previous!=null) body.addProperty("opaque",previous.toString());
        return new Ticket(run(account,"POST",qrPath(group,invitation)+(previous==null?"issue":"refresh"),
                body,java.util.Objects.requireNonNull(period),null));
    }

    public void revokeGroup(UUID group,UUID period,UUID invitation,UUID opaque) {
        var body=new JsonObject();
        body.addProperty("opaque",opaque.toString());
        run(account,"POST",qrPath(group,invitation)+"revoke",body,java.util.Objects.requireNonNull(period),null);
    }

    public final class Preview {
        private final UUID opaque;
        public final UUID group;
        public final String title;
        public final Instant expires;
        private Preview(UUID code,JsonObject row) {
            if(row.size()!=3 || !row.getAsJsonPrimitive("title").isString()) throw new IllegalArgumentException();
            opaque=code;
            group=canonical(row.get("groupId").getAsString());
            title=row.get("title").getAsString();
            expires=Instant.parse(row.get("expiresAt").getAsString());
        }

        // Invoke only from the explicit confirmation action on this session's preview.
        public UUID confirm() {
            var body=new JsonObject();
            body.addProperty("opaque",opaque.toString());
            var receipt=post(account,"/api/v1/group-invitations/qr/confirm",body);
            if(receipt.size()!=2 || !group.equals(canonical(receipt.get("groupId").getAsString())))
                throw new IllegalArgumentException();
            return canonical(receipt.get("invitationId").getAsString());
        }
    }

    public Preview previewGroup(String payload) {
        UUID code=canonical(payload);
        var body=new JsonObject();
        body.addProperty("opaque",code.toString());
        return new Preview(code,post(account,"/api/v1/group-invitations/qr/preview",body));
    }

    public JsonObject get(Scope s,String path){return run(s,"GET",path,null,null,null);}
    public JsonObject post(Scope s,String path,JsonObject body){return run(s,"POST",path,body,null,null);}
    private Instant evidence(UUID id,int index){
        Instant[] times=new Instant[2];
        try{
            var row=run(account,"GET",BASE+id,null,null,times);
            if(!id.toString().equals(row.get("id").getAsString()) ||
                    !account.account().toString().equals(row.get(index==0?"recipient":"sender").getAsString()))
                throw new IllegalArgumentException();
            if(index==0 && !"PENDING".equals(row.get("status").getAsString())){
                requests.invalidate();
                return null;
            }
            return times[index];
        }catch(RuntimeException error){requests.invalidate();throw error;}
    }
    public Instant created(UUID id){return evidence(id,0);}
    public Instant rejected(UUID id){return evidence(id,1);}
    public Instant now(){return java.util.Objects.requireNonNull(serverTime);}
    public void cancel(UUID group,UUID period,UUID invite){
        run(account,"DELETE","/api/v1/groups/"+group+"/invitations/"+invite,null,java.util.Objects.requireNonNull(period),null);
    }
    public void disband(UUID group,UUID period,UUID operation){
        run(account,"PUT","/api/v1/groups/"+group+"/disband/"+operation,null,java.util.Objects.requireNonNull(period),null);
    }
    public void revoke(){run(account,"DELETE",QR,null,null,null);}
    public JsonObject code(String opaque){
        var data=new JsonObject();
        if(opaque!=null)data.addProperty("opaque",opaque);
        var value=post(account,opaque==null?QR:QR+"/verify",opaque==null?null:data);
        long now=System.currentTimeMillis();
        if(value.size()!=2 || !value.get("expiresAt").toString().matches("[0-9]{1,18}"))throw new IllegalArgumentException();
        long expiry=value.get("expiresAt").getAsLong();
        if(expiry<=now)throw new IllegalArgumentException();
        if(opaque==null){
            if(!value.getAsJsonPrimitive("opaque").isString()||value.get("opaque").getAsString().isEmpty())throw new IllegalArgumentException();
        }else UUID.fromString(value.get("peer").getAsString());
        return value;
    }
}
