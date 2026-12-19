package com.nexa.chat.lab;

import com.google.gson.*;
import com.nexa.chat.feature.messaging.advanced.ChatAdmission;
import com.nexa.chat.feature.messaging.inbox.PremiumEvents;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import okhttp3.*;
import static com.nexa.chat.lab.LabTransport.*;
import static org.junit.Assert.*;

/** Synthetic input only. No device location, microphone, shared database or serving fallback. */
public final class WireDevice {
    private static LabTransport transport(Scope session, HttpUrl url, OkHttpClient http, Type type, JsonObject row) {
        var admission = new ChatAdmission(session,type,id(row,"conversationId"),
                id(row,type==Type.GROUP ? "membershipPeriod" : "directAuthorityId"),
                decimal(row,"visibilityRevision").longValueExact());
        return new LabTransport(url,http,admission,()->true,true);
    }

    public static void run(Scope a, HttpUrl app, OkHttpClient writer, JsonArray left,
                           Scope b, HttpUrl replica, OkHttpClient reader, JsonArray right) throws Exception {
        for (Type type : List.of(Type.DIRECT,Type.GROUP)) {
            boolean tested=false;
            for (var item : left) {
                var source=item.getAsJsonObject();
                if (source.get("directAuthorityId").isJsonNull() != (type==Type.GROUP)) continue;
                for (var target : right) {
                    var row=target.getAsJsonObject();
                    if (!source.get("conversationId").equals(row.get("conversationId"))) continue;
                    try (var tx=transport(a,app,writer,type,source);
                         var rx=transport(b,replica,reader,type,row)) {
                        exercise(tx,rx,id(row.getAsJsonObject("lastVisibleMessage"),"id"));
                        tested=true;
                    }
                    break;
                }
                if (tested) break;
            }
            assertTrue("No shared "+type,tested);
        }
    }

    private static void exercise(LabTransport tx, LabTransport rx, UUID parent) throws Exception {
        var queue=new LinkedBlockingQueue<String>();
        var accepted=new CompletableFuture<Boolean>();
        var request=new Request.Builder().url(rx.origin.resolve("/realtime"))
                .header("Sec-WebSocket-Protocol",WireTrial.PROTOCOL).build();
        var socket=rx.client.newWebSocket(request,new WebSocketListener() {
            public void onOpen(WebSocket ws, Response response){ accepted.complete(PremiumEvents.negotiated(response)); }
            public void onMessage(WebSocket ws,String text){ queue.add(text); }
            public void onFailure(WebSocket ws,Throwable t,Response response){ accepted.complete(false); }
        });
        var changes=new AtomicInteger();
        try (var trial=new WireTrial(rx,changes::incrementAndGet)) {
            assertTrue(accepted.get(10,TimeUnit.SECONDS));
            var ready=frame(queue,"connection.ready");
            UUID gen=id(ready,"connectionGeneration");
            var sub=new JsonObject();
            sub.addProperty("conversationId",rx.scope.conversation.toString());
            var response=rx.result(new Request.Builder().url(rx.origin.resolve("/realtime/subscriptions"))
                    .header("X-Realtime-Connection",gen.toString()).header("X-Nexa-Retirement","1")
                    .post(json(sub)),201).getAsJsonObject();
            trial.bind(gen,id(response,"subscriptionId"),socket::send);
            trial.consume(frame(queue,"timeline.page").toString());
            var reply=new JsonObject();
            reply.addProperty("clientMessageId",UUID.randomUUID().toString());
            reply.addProperty("replyToMessageId",parent.toString());
            reply.addProperty("body","Disposable reply");
            var ack=tx.object(tx.route("reply").post(json(reply)));
            assertEquals(ack,tx.object(tx.route("reply").post(json(reply))));
            assertEquals(reply.get("clientMessageId"),ack.get("clientMessageId"));
            UUID mid=id(ack,"messageId");
            assertEquals(parent,id(ack,"replyToMessageId"));
            verify(queue,trial,mid,"TEXT");
            assertEquals(parent,id(rx.object(rx.route("history/"+mid+"/reply")),"replyToMessageId"));
            var action=new JsonObject();
            action.addProperty("operationId",UUID.randomUUID().toString());
            action.addProperty("expectedRevision","0");
            action.addProperty("emoji","👍");
            String route="messages/"+mid+"/reactions";
            var result=rx.object(rx.resource(route).put(json(action)));
            assertEquals(result,rx.object(rx.resource(route).put(json(action))));
            assertEquals(result,rx.object(rx.resource(route)));
            var messages=new LabMessages(rx,Runnable::run,status->fail());
            var aggregate=messages.parse(mid,result);
            assertEquals("👍",aggregate.mine);
            action.addProperty("operationId",UUID.randomUUID().toString());
            action.addProperty("expectedRevision",Long.toString(aggregate.revision));
            action.add("emoji",JsonNull.INSTANCE);
            var removed=rx.object(rx.resource(route).put(json(action)));
            assertNull(messages.parse(mid,removed).mine);
            int prior=changes.get();
            var typed=new LabTyped(tx);
            var receive=new LabTyped(rx);
            UUID point=typed.sendLocation(0,0,null,()->true);
            verify(queue,trial,point,"LOCATION");
            assertTrue(receive.mapUri(point).startsWith("geo:"));
            assertEquals(prior+1,changes.get());
            var audio=LabTyped.wav(new byte[32000]);
            UUID op=UUID.randomUUID();
            typed.stage(op,audio);
            UUID voice=typed.sendVoice(op);
            verify(queue,trial,voice,"VOICE");
            assertArrayEquals(audio,receive.playback(voice));
            if (rx.scope.type==Type.DIRECT) {
                rx.acknowledgeReceived(voice);
                assertNotNull(tx.senderReceipt(voice).deliveredAt);
            } else {
                var media=new LabMedia(tx);
                byte[] bytes=("%PDF-1.7\n"+"hello".repeat(100)+"\n%%EOF\n").getBytes(java.nio.charset.StandardCharsets.US_ASCII);
                var file=media.upload(UUID.randomUUID(),"application/pdf",bytes);
                media.cancel(file);
                file=media.upload(UUID.randomUUID(),"application/pdf",bytes);
                UUID linked=media.settle(UUID.randomUUID(),null,List.of(file));
                verify(queue,trial,linked,"MEDIA");
                assertArrayEquals(bytes,new LabMedia(rx).download(linked,file));
            }
            android.util.Log.i("NexaGroupEvidence","Trial "+rx.scope.type+" 33444->33445 negotiated page, LIVE and protected REST PASS");
        } finally { socket.cancel(); }
    }

    private static void verify(BlockingQueue<String> queue,WireTrial trial,UUID expected,String kind) throws Exception {
        var live=frame(queue,"timeline.live");
        var payload=live.getAsJsonObject("payload");
        assertEquals(expected,id(payload,"messageId"));
        assertEquals(kind,string(payload,"kind"));
        trial.consume(live.toString());
        trial.consume(live.toString());
    }

    private static JsonObject frame(BlockingQueue<String> queue,String type) throws Exception {
        var text=queue.poll(12,TimeUnit.SECONDS);
        assertNotNull("missing "+type,text);
        var result=JsonParser.parseString(text).getAsJsonObject();
        assertEquals(type,string(result,"type"));
        return result;
    }
}
