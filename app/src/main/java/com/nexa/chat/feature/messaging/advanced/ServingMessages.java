package com.nexa.chat.feature.messaging.advanced;

import com.google.gson.*;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxWire.Capabilities;
import java.io.*;
import java.security.*;
import java.time.Instant;
import java.util.*;
import java.util.function.BooleanSupplier;
import okhttp3.*;

/** Scoped serving transport. A single worker owns the projection for one negotiated subscription. */
public final class ServingMessages implements AutoCloseable {
    private final HttpUrl origin;
    private final Call.Factory http;
    private final ChatAdmission scope;
    private final Capabilities caps;
    private final BooleanSupplier current;
    private final boolean group;
    private final String root;
    private final Map<UUID,Long> visible=new HashMap<>();
    private final TreeMap<Long,UUID> order=new TreeMap<>();
    private volatile boolean closed;
    private volatile Call running;

    public static ServingMessages foreground(Call.Factory http, HttpUrl origin, ChatAdmission scope,
            Capabilities caps, BooleanSupplier current) {
        if (!origin.isHttps() || !origin.equals(HttpUrl.get(com.nexa.chat.BuildConfig.AUTH_BASE_URL))
                || !caps.premiumWss || !caps.timeline) throw new IllegalArgumentException();
        return new ServingMessages(http,origin,scope,caps,current,true);
    }

    ServingMessages(Call.Factory http,HttpUrl origin,ChatAdmission scope,Capabilities caps,BooleanSupplier current){
        this(http,origin,scope,caps,current,false);
    }

    private ServingMessages(Call.Factory http,HttpUrl origin,ChatAdmission scope,Capabilities caps,
                            BooleanSupplier current,boolean foreground){
        if(!foreground && (!origin.isHttps() || !(origin.host().equals("127.0.0.1") || origin.host().equals("10.0.2.2"))
                || (origin.port()!=36444 && origin.port()!=36445) || !caps.timeline)) throw new IllegalArgumentException();
        this.http=http;
        this.origin=origin;
        this.scope=scope;
        this.caps=caps;
        this.current=current;
        group=scope.type.name().equals("GROUP");
        root="/api/v1/"+(group?"groups/":"conversations/")+scope.conversation;
    }

    public void ensureCurrent(){check();}
    public boolean currentAdmission(){return !closed && current.getAsBoolean();}

    private void check(){
        if(closed || !current.getAsBoolean()){close();throw new IllegalStateException("Retired");}
    }

    private static void require(boolean valid){if(!valid) throw new IllegalArgumentException("Invalid serving data");}

    private Request.Builder request(String path){
        check();
        return new Request.Builder().url(origin.resolve(root+path)).tag(ChatAdmission.class,scope)
                .header(group?"X-Membership-Period":"X-Direct-Authority",scope.lineage.toString())
                .header("X-Visibility-Revision",Long.toString(scope.visibility));
    }

    public JsonArray history() throws IOException {
        var rows=new JsonArray();
        var cursors=new HashSet<String>();
        String cursor=null;
        String parameter="cursor";
        do {
            var b=request("/messages?limit=100");
            if(cursor!=null) {
                require(cursors.size()<32 && cursors.add(cursor));
                b.url(b.build().url().newBuilder().addQueryParameter(parameter,cursor).build());
            }
            var page=json(b.build()).getAsJsonObject();
            rows.addAll(page.getAsJsonArray("items"));
            String key=page.has("nextBeforeSequence") ? "nextBeforeSequence" : "nextCursor";
            parameter=key.equals("nextBeforeSequence") ? "beforeSequence" : "cursor";
            cursor=page.has(key) && !page.get(key).isJsonNull() ? page.get(key).getAsString():null;
            if(cursor!=null && parameter.equals("beforeSequence")){
                var items=page.getAsJsonArray("items");
                require(cursor.matches("[1-9][0-9]{0,18}") && items.size()>0 &&
                        cursor.equals(items.get(items.size()-1).getAsJsonObject().get("serverSequence").getAsString()));
            }
        } while(cursor!=null);
        var next=new HashMap<UUID,Long>();
        var sorted=new TreeMap<Long,UUID>();
        for(var item:rows){
            var row=item.getAsJsonObject();
            UUID id=UUID.fromString(row.get("messageId").getAsString());
            if(row.has("conversationId")) require(scope.conversation.toString().equals(row.get("conversationId").getAsString()));
            long sequence=Long.parseLong(row.get("serverSequence").getAsString());
            require(sequence>0 && next.put(id,sequence)==null && sorted.put(sequence,id)==null);
            Instant.parse(row.get("createdAt").getAsString());
        }
        synchronized(this){
            check();
            next.forEach((id,seq)->{
                require(!visible.containsKey(id)||visible.get(id).equals(seq));
                require(!order.containsKey(seq)||order.get(seq).equals(id));
            });
            visible.clear();visible.putAll(next);
            order.clear();order.putAll(sorted);
        }
        return rows;
    }

    /** Classic DIRECT metadata is only usable when it matches an already admitted canonical row.
     * Its read contract uses the same account and grant, with opaque cursor pagination. */
    public Map<UUID,JsonObject> directFiles(Map<UUID,JsonObject> wanted) throws IOException {
        check();
        require(!group && !wanted.isEmpty() && com.nexa.chat.BuildConfig.DEBUG && com.nexa.chat.BuildConfig.STAGE_MEDIA);
        Map<UUID,JsonObject> result=new HashMap<>();
        for(var entry:wanted.entrySet()){
            var source=entry.getValue();
            synchronized(this){
                check();
                require(entry.getKey().toString().equals(source.get("messageId").getAsString())
                        && scope.conversation.toString().equals(source.get("conversationId").getAsString())
                        && "MEDIA".equals(source.get("type").getAsString())
                        && Objects.equals(visible.get(entry.getKey()),source.get("serverSequence").getAsLong()));
            }
        }
        Set<String> cursors=new HashSet<>();
        String cursor=null;
        do {
            // R1 exposes attachment metadata. Its cursor and schema are distinct from
            // the canonical serving route, selected by X-Visibility-Revision.
            Request.Builder b=new Request.Builder().url(origin.resolve(root+"/messages?limit=100"))
                    .tag(ChatAdmission.class,scope).header("X-Direct-Authority",scope.lineage.toString())
                    .header("Cache-Control","no-store");
            if(cursor!=null){
                require(cursors.size()<32 && cursors.add(cursor));
                b.url(b.build().url().newBuilder().addQueryParameter("cursor",cursor).build());
            }
            var page=json(b.build()).getAsJsonObject();
            for(var item:page.getAsJsonArray("items")){
                var row=item.getAsJsonObject();
                UUID id=UUID.fromString(row.get("messageId").getAsString());
                JsonObject original=wanted.get(id);
                if(original==null) continue;
                synchronized(this){
                    check();
                    require(Objects.equals(visible.get(id),original.get("serverSequence").getAsLong()));
                }
                if(!sameMedia(original,row) || !scope.conversation.toString().equals(row.get("conversationId").getAsString()))
                    continue;
                require(result.put(id,row)==null);
            }
            cursor=page.has("nextCursor") && !page.get("nextCursor").isJsonNull()
                    ? page.get("nextCursor").getAsString():null;
        } while(cursor!=null && result.size()<wanted.size());
        // The classic API authorizes the account and conversation. Require a fresh canonical
        // response under this exact visibility revision and grant before returning anything.
        if(result.isEmpty())return result;
        Map<UUID,JsonObject> verified=new HashMap<>();
        for(var element:history()){
            var scoped=element.getAsJsonObject();
            UUID id=UUID.fromString(scoped.get("messageId").getAsString());
            var legacy=result.get(id);
            if(legacy!=null && sameMedia(scoped,legacy))verified.put(id,legacy);
        }
        check();
        return verified;
    }

    static boolean sameMedia(JsonObject canonical,JsonObject legacy){
        if(!legacy.has("attachments") || !legacy.get("attachments").isJsonArray()
                || legacy.getAsJsonArray("attachments").size()==0) return false;
        for(String field:List.of("messageId","conversationId","senderId","serverSequence","type"))
            if(!canonical.has(field) || !canonical.get(field).equals(legacy.get(field))) return false;
        return "MEDIA".equals(canonical.get("type").getAsString())
                && Instant.parse(canonical.get("createdAt").getAsString()).equals(Instant.parse(legacy.get("createdAt").getAsString()));
    }

    public synchronized List<UUID> visibleOrder(){
        check();
        return new ArrayList<>(order.values());
    }

    private JsonObject packet(UUID operation,String kind){
        check();
        var data=new JsonObject();
        data.addProperty("clientMessageId",operation.toString());
        data.addProperty(group?"messageType":"type",kind);
        return data;
    }

    private Request post(JsonObject data){
        return request("/messages").post(RequestBody.create(data.toString(),MediaType.get("application/json"))).build();
    }

    public synchronized Request reply(UUID operation,String text,UUID target){
        check();
        require(caps.reply && visible.containsKey(target) && !text.trim().isEmpty());
        var data=packet(operation,"TEXT");
        data.addProperty("body",text);
        data.addProperty("replyToMessageId",target.toString());
        return post(data);
    }

    public static final class Preview {
        public final double latitude,longitude;
        private final ServingMessages owner;
        private boolean consumed;
        private Preview(ServingMessages owner,double lat,double lon){
            require(Math.abs(lat)<=90 && Math.abs(lon)<=180);
            this.owner=owner;latitude=lat;longitude=lon;
        }
    }

    public Preview preview(double lat,double lon){
        check();require(caps.location);
        return new Preview(this,lat,lon);
    }

    public synchronized Request location(UUID operation,Preview preview,boolean consent){
        require(caps.location && consent && preview.owner==this && !preview.consumed);
        preview.consumed=true;
        var data=packet(operation,"LOCATION");
        data.addProperty("consent",true);
        var point=new JsonObject();
        point.addProperty("latitude",preview.latitude);
        point.addProperty("longitude",preview.longitude);
        data.add("point",point);
        return post(data);
    }

    public Request voice(UUID upload){
        require(caps.voice);
        return post(packet(upload,"VOICE"));
    }

    public Request media(UUID op,List<UUID> ids,String caption){
        require(group && caps.groupMedia && !ids.isEmpty() && ids.size()<=8
                && new HashSet<>(ids).size()==ids.size());
        var data=packet(op,"MEDIA");
        var array=new JsonArray();
        for(UUID id:ids) array.add(id.toString());
        data.add("attachmentIds",array);
        if(caption!=null) data.addProperty("body",caption);
        return post(data);
    }

    public static String sha(byte[] bytes){
        try{
            var result=new StringBuilder();
            for(byte b:MessageDigest.getInstance("SHA-256").digest(bytes))
                result.append(String.format(Locale.ROOT,"%02x",b & 255));
            return result.toString();
        } catch(NoSuchAlgorithmException impossible){throw new AssertionError(impossible);}
    }

    private Request.Builder upload(UUID operation,boolean voice){
        require(voice?caps.voice:group && caps.groupMedia);
        return request((voice?"/voice-uploads/":"/uploads/")+operation);
    }

    public Request cancel(UUID operation,boolean voice){return upload(operation,voice).delete().build();}

    public Request stage(UUID op,byte[] bytes,String mime){
        boolean voice="audio/wav".equals(mime);
        if(voice) validateWave(bytes);
        else require(allowed(mime,bytes.length));
        byte[] copy=bytes.clone();
        return upload(op,voice).header("X-Content-SHA256",sha(copy))
                .put(RequestBody.create(copy,MediaType.get(mime))).build();
    }

    private static boolean allowed(String mime,int size){
        if(size<=0) return false;
        switch(mime){
            case "image/png": case "image/jpeg": return size<=8*1024*1024;
            case "application/pdf": return size<=16*1024*1024;
            case "video/mp4": return size<=32*1024*1024;
            default: return false;
        }
    }

    public static byte[] wave(byte[] pcm) {
        require(pcm.length>0 && pcm.length<=1920000 && pcm.length%2==0);
        return java.nio.ByteBuffer.allocate(44+pcm.length).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                .putInt(0x46464952).putInt(36+pcm.length).putInt(0x45564157)
                .putInt(0x20746d66).putInt(16).putShort((short)1).putShort((short)1)
                .putInt(16000).putInt(32000).putShort((short)2).putShort((short)16)
                .putInt(0x61746164).putInt(pcm.length).put(pcm).array();
    }

    public void discard(UUID operation,boolean voice) throws IOException {
        check();
        try (Response response=http.newCall(cancel(operation,voice)).execute()) {
            if(response.code()!=204) throw new IOException("Cancellation rejected");
        }
    }

    private static void validateWave(byte[] wav){
        require(wav.length>44 && wav.length<=1920044 && wav.length%2==0);
        require(Arrays.equals(wav,wave(Arrays.copyOfRange(wav,44,wav.length))));
    }

    public JsonObject send(Request packet) throws IOException {
        var result=json(packet).getAsJsonObject();
        var message=result.getAsJsonObject("message");
        var ack=result.getAsJsonObject("acknowledgement");
        for(String field:Arrays.asList("messageId","serverSequence","replyToMessageId"))
            require(message.has(field) && message.get(field).equals(ack.get(field)));
        if(message.has("attachments")) require(message.get("attachments").equals(ack.get("attachments")));
        return message;
    }

    public synchronized Request detail(UUID mid,String part){
        check();
        require(visible.containsKey(mid));
        require(("typed".equals(part) && (caps.location||caps.voice)) || ("audio".equals(part)&&caps.voice)
                || ("attachments".equals(part)&&group&&caps.groupMedia));
        return request("/messages/"+mid+"/"+part).build();
    }

    public JsonObject typed(UUID message) throws IOException {
        var dto=json(detail(message,"typed")).getAsJsonObject();
        String kind=dto.get("kind").getAsString();
        synchronized(this){
            check();
            require(message.toString().equals(dto.get("messageId").getAsString())
                    && Objects.equals(visible.get(message),dto.get("serverSequence").getAsLong()));
        }
        if(kind.equals("LOCATION")) preview(dto.get("latitude").getAsDouble(),dto.get("longitude").getAsDouble());
        else require(caps.voice && kind.equals("VOICE") && "audio/wav".equals(dto.get("mime").getAsString())
                && "PCM_S16LE".equals(dto.get("codec").getAsString()) && dto.get("rate").getAsInt()==16000);
        return dto;
    }

    public byte[] audio(UUID mid) throws IOException {
        var info=typed(mid);
        int n=info.get("bytes").getAsInt();
        require(n>44 && n<=1920044 && n==44+2*info.get("samples").getAsInt());
        byte[] data=read(detail(mid,"audio"),n,"audio/wav");
        require(data.length==n && sha(data).equals(info.get("sha256").getAsString()));
        validateWave(data);
        return data;
    }

    public byte[] download(UUID mid,UUID file) throws IOException {
        var files=json(detail(mid,"attachments")).getAsJsonArray();
        for(var element:files){
            var item=element.getAsJsonObject();
            if(!file.toString().equals(item.get("attachmentId").getAsString())) continue;
            int size=item.get("sizeBytes").getAsInt();
            String mime=item.get("mimeType").getAsString();
            require(size>0 && size<=33554432);
            require(allowed(mime,size));
            var data=read(request("/messages/"+mid+"/attachments/"+file).build(),size,"application/octet-stream");
            require(data.length==size && sha(data).equals(item.get("checksum").getAsString()));
            return data;
        }
        throw new IOException("Attachment unavailable");
    }

    public JsonElement json(Request request) throws IOException {
        return JsonParser.parseString(new String(read(request,2097152,null),java.nio.charset.StandardCharsets.UTF_8));
    }

    private byte[] read(Request request,int max,String mime) throws IOException {
        require(request.tag(ChatAdmission.class)==scope && request.url().encodedPath().startsWith(root+"/") && request.url().host().equals(origin.host())
                && request.url().port()==origin.port() && request.url().isHttps());
        Call call=http.newCall(request);
        running=call;
        try{
            check();
            try(Response response=call.execute()){
                if(response.code()!=200) throw new IOException("Serving HTTP "+response.code());
                if(mime!=null) require(mime.equalsIgnoreCase(response.header("Content-Type")));
                var input=response.body().byteStream();
                var buffer=new ByteArrayOutputStream();
                byte[] chunk=new byte[65536];
                for(int n;(n=input.read(chunk))!=-1;){
                    check();require(buffer.size()+n<=max);
                    buffer.write(chunk,0,n);
                }
                check();
                return buffer.toByteArray();
            }
        } finally {running=null;}
    }

    @Override public synchronized void close(){
        closed=true;
        Call call=running;
        if(call!=null) call.cancel();
        order.clear();visible.clear();
    }
}
