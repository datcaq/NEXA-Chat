package com.nexa.chat.feature.messaging.v4;

import com.google.gson.*;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Scope;
import java.time.*;
import java.util.*;
import java.util.function.Supplier;
import static com.nexa.chat.feature.messaging.v4.MessagingContract.*;

/** Package 2 serial adapter. HTTP available in isolated debug only. Use only on one serial worker. */
public final class RequestTransport implements MessagingContract, AutoCloseable {
    public enum Direction { INCOMING, OUTGOING }
    public static final Duration TTL=Duration.ofDays(7), COOLDOWN=Duration.ofHours(24);
    private static final String BASE="/api/v1/message-requests";

    /** Authenticated exchange boundary. No invented HTTP fields for timestamps or snapshots. */
    interface Exchange {
        JsonObject get(Scope owner,String path);
        JsonObject post(Scope owner,String path,JsonObject body);
    }
    public static final class Denied extends RuntimeException {
        public final int status;
        public Denied(int status){super("Request status "+status);this.status=status;}
    }

    /** Policy timestamps from detail headers or fixtures. */
    interface Timing {
        Instant created(UUID request);
        Instant rejected(UUID request);
        Instant now();
    }
    private final Timing timing;
    private final Scope owner;
    private final Supplier<Scope> current;
    private final Exchange exchange;
    private final Map<UUID,Request> rows=new LinkedHashMap<>();
    private boolean closed, ready;
    private long generation;
    RequestTransport(Scope owner,Supplier<Scope> current,Exchange fixtures,Timing timing){
        this.timing=Objects.requireNonNull(timing);
        this.owner=Objects.requireNonNull(owner);this.current=current;exchange=fixtures;
    }

    static boolean withinTtl(Instant created,Instant now){
        return created!=null && !now.isBefore(created) && now.isBefore(created.plus(TTL));
    }
    static boolean cooldownPassed(Instant rejected,Instant now){
        return rejected!=null && !now.isBefore(rejected.plus(COOLDOWN));
    }

    private void check(long ticket){
        if(!owner.equals(current.get())) close();
        if(closed || generation!=ticket || exchange==null) throw new IllegalStateException("Retired request scope");
    }

    private static void require(boolean valid){if(!valid) throw new IllegalArgumentException("Request DTO");}
    private static UUID uuid(JsonElement value){
        require(value.getAsJsonPrimitive().isString());
        UUID id=UUID.fromString(value.getAsString());
        require(id.toString().equals(value.getAsString()));
        return id;
    }

    private Request decode(JsonObject obj){
        require(obj.size()==6 && obj.getAsJsonPrimitive("revision").isNumber()
                && obj.get("revision").toString().matches("0|[1-9][0-9]{0,18}")
                && obj.getAsJsonPrimitive("unread").isBoolean());
        Request r=new Request(uuid(obj.get("id")),uuid(obj.get("sender")),uuid(obj.get("recipient")),
                Long.parseLong(obj.get("revision").getAsString()),Status.valueOf(obj.get("status").getAsString()),
                obj.get("unread").getAsBoolean());
        require(owner.account().equals(r.sender)||owner.account().equals(r.recipient));
        var old=rows.get(r.id);
        if(old!=null) require(r.sender.equals(old.sender) && r.recipient.equals(old.recipient)
                && r.revision>=old.revision && (old.status==r.status ||
                old.status==Status.PENDING && r.revision>old.revision));
        return r;
    }

    public List<Request> refresh(){ return refresh(20); }
    public List<Request> refresh(int limit){
        require(limit>=1 && limit<=50);
        long token=++generation;
        check(token);
        ready=false;
        var next=new LinkedHashMap<UUID,Request>();
        var pending=new HashSet<UUID>();
        for(Direction direction:Direction.values()){
            var cursors=new HashSet<UUID>();
            UUID cursor=null;
            do {
                check(token);
                String url=BASE+"?direction="+direction+"&limit="+limit+(cursor==null?"":"&cursor="+cursor);
                var page=exchange.get(owner,url);
                check(token);
                require(page.size()==2 && page.has("nextCursor") && page.getAsJsonArray("items").size()<=limit);
                for(var item:page.getAsJsonArray("items")){
                    var row=decode(item.getAsJsonObject());
                    boolean incoming=direction==Direction.INCOMING;
                    require(owner.account().equals(incoming?row.recipient:row.sender) && next.put(row.id,row)==null);
                    if(row.status==Status.PENDING) require(pending.add(incoming?row.sender:row.recipient));
                }
                cursor=page.get("nextCursor").isJsonNull()?null:uuid(page.get("nextCursor"));
                require(cursor==null || cursors.add(cursor) && cursors.size()<=1000);
            } while(cursor!=null);
        }
        check(token);
        rows.clear();rows.putAll(next);ready=true;
        return Collections.unmodifiableList(new ArrayList<>(rows.values()));
    }

    public Request detail(UUID id){
        long token=generation;
        check(token);
        try {
            var raw=exchange.get(owner,BASE+"/"+id);
            check(token);
            var row=decode(raw);
            require(id.equals(row.id));
            rows.put(id,row);
            return row;
        } catch(RuntimeException failure){invalidate();throw failure;}
    }

    public Integer unread(){
        if(closed || !owner.equals(current.get())){close();return null;}
        if(!ready) return null;
        int count=0;
        for(var r:rows.values()) if(r.status==Status.PENDING && r.unread && owner.account().equals(r.recipient)) count++;
        return count;
    }

    @Override public boolean submit(Command cmd){
        long token=generation;
        check(token);
        if(!ready || !owner.equals(cmd.scope)) return false;
        String path=BASE;
        var body=new JsonObject();
        body.addProperty("operationId",cmd.operation.toString());
        if(cmd.action==Action.REQUEST){
            if(owner.account().equals(cmd.target)) return false;
            for(var row:rows.values()){
                if(row.status==Status.PENDING && (row.sender.equals(cmd.target)||row.recipient.equals(cmd.target)))
                    return false;
                if(row.recipient.equals(cmd.target) && row.status==Status.REJECTED
                        && !cooldownPassed(timing.rejected(row.id),timing.now())) return false;
            }
            body.addProperty("recipientId",cmd.target.toString());
        } else if(cmd.action==Action.ACCEPT || cmd.action==Action.REJECT){
            var row=rows.get(cmd.target);
            if(row==null || row.status!=Status.PENDING || !owner.account().equals(row.recipient)
                    || !Long.valueOf(row.revision).equals(cmd.expectedRevision)) return false;
            if(!withinTtl(timing.created(row.id),timing.now())) return false;
            check(token);
            path+="/"+row.id+(cmd.action==Action.ACCEPT?"/accept":"/reject");
            body.addProperty("expectedRevision",cmd.expectedRevision);
        } else return false;
        try {
            check(token);
            var result=exchange.post(owner,path,body);
            check(token);
            var row=decode(result);
            if(cmd.action==Action.REQUEST) require(row.status==Status.PENDING && row.sender.equals(owner.account()) && row.recipient.equals(cmd.target));
            else require(row.id.equals(cmd.target) && row.revision>cmd.expectedRevision && row.status==(cmd.action==Action.ACCEPT?Status.ACCEPTED:Status.REJECTED));
            return true;
        } finally { if(token==generation) invalidate(); }
    }

    public void invalidate(){generation++;ready=false;}
    @Override public void close(){closed=true;invalidate();rows.clear();}
}
