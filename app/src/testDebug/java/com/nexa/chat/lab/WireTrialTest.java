package com.nexa.chat.lab;

import com.google.gson.*;
import com.nexa.chat.feature.messaging.advanced.ChatAdmission;
import com.nexa.chat.feature.messaging.inbox.PremiumEvents;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import okhttp3.*;
import org.junit.*;
import static java.util.UUID.randomUUID;
import static org.junit.Assert.*;

public class WireTrialTest {
    final JsonObject vectors;
    final AtomicBoolean current = new AtomicBoolean(true);
    final AtomicInteger refresh = new AtomicInteger();
    final List<JsonObject> sent = new ArrayList<>();
    JsonObject page;
    WireTrial trial;
    LabTransport lab;

    public WireTrialTest() throws IOException {
        try (var in = getClass().getResourceAsStream("/tv3-wire-trial.json");
             var reader = new InputStreamReader(Objects.requireNonNull(in), java.nio.charset.StandardCharsets.UTF_8)) {
            vectors = JsonParser.parseReader(reader).getAsJsonObject();
        }
    }

    void start(Type type) {
        page = vectors.getAsJsonObject(type == Type.GROUP ? "trial-group" : "trial-direct");
        var scope = new ChatAdmission(new Scope(randomUUID(), randomUUID(), randomUUID()), type,
                LabTransport.id(page,"conversationId"), LabTransport.id(page,"lineage"),
                page.get("visibilityRevision").getAsLong());
        lab = new LabTransport(HttpUrl.get("https://localhost:33444/"), new OkHttpClient(), scope, current::get);
        trial = new WireTrial(lab, refresh::incrementAndGet);
        trial.sync();
        assertTrue(sent.isEmpty());
        bind();
    }

    void bind() {
        trial.bind(LabTransport.id(page,"connectionGeneration"), LabTransport.id(page,"subscriptionId"),
                text -> sent.add(JsonParser.parseString(text).getAsJsonObject()));
    }

    @After public void close() { if (lab != null) lab.close(); }

    @Test public void exactOfferAndEchoOnlyOnIsolatedTrialNodes() {
        assertTrue(WireTrial.allowed(HttpUrl.get("https://10.0.2.2:33445/")));
        for (String host : List.of("localhost:33443","localhost:36444","localhost:30444","example.org:33444"))
            assertFalse(WireTrial.allowed(HttpUrl.get("https://" + host)));
        String h = "Sec-WebSocket-Protocol";
        var request = new Request.Builder().url("https://localhost:33444/realtime")
                .header(h, WireTrial.PROTOCOL).build();
        var response = new Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(101).message("Switching Protocols").header(h, WireTrial.PROTOCOL);
        assertTrue(PremiumEvents.negotiated(response.build()));
        assertFalse(PremiumEvents.negotiated(response.request(request.newBuilder()
                .addHeader(h, LabSocket.PROTOCOL).build()).build()));
        assertFalse(PremiumEvents.negotiated(response.request(request).addHeader(h, WireTrial.PROTOCOL).build()));
        assertFalse(PremiumEvents.negotiated(response.header(h, LabSocket.PROTOCOL).build()));
        assertFalse(PremiumEvents.negotiated(response.removeHeader(h).build()));
    }

    @Test public void directAfterSequenceAndReconnect() {
        start(Type.DIRECT);
        assertEquals(vectors.get("trial-request"), sent.get(0));
        assertTrue(trial.consume(page.toString()));
        trial.consume(page.toString());
        assertEquals(1, refresh.get());
        trial.sync();
        assertEquals("6", sent.get(1).get("afterSequence").getAsString());
        var stale = page.deepCopy();
        page.addProperty("connectionGeneration", randomUUID().toString());
        page.addProperty("subscriptionId", randomUUID().toString());
        bind();
        assertEquals("0", sent.get(2).get("afterSequence").getAsString());
        trial.consume(stale.toString());
        assertEquals(1, refresh.get());
        trial.consume(page.toString());
        assertEquals(2, refresh.get());
    }

    @Test public void groupPeriodAndVisibilityFenced() {
        start(Type.GROUP);
        for (String name : List.of("lineage","conversationId","connectionGeneration","subscriptionId","visibilityRevision")) {
            var other = page.deepCopy();
            other.addProperty(name, name.equals("visibilityRevision") ? "8" : randomUUID().toString());
            trial.consume(other.toString());
        }
        assertEquals(0, refresh.get());
        trial.consume(page.toString());
        assertEquals(1, refresh.get());
        trial.sync();
        current.set(false);
        trial.consume(page.toString());
        trial.sync();
        assertEquals(2, sent.size());
        assertEquals(1, refresh.get());
        assertThrows(IllegalArgumentException.class, this::bind);
    }

    @Test public void emptyPageAndOversizedOrNoncanonicalPagesDoNotInvalidate() {
        start(Type.GROUP);
        var rows = page.getAsJsonArray("items");
        var item = rows.get(0).getAsJsonObject();
        item.addProperty("lane", "typed");
        assertThrows(IllegalArgumentException.class, () -> trial.consume(page.toString()));
        item.addProperty("lane", "canonical");
        for (int i = rows.size(); i < 17; i++) {
            var next = item.deepCopy();
            next.addProperty("id", randomUUID().toString());
            next.addProperty("sequence", Integer.toString(i + 1));
            rows.add(next);
        }
        assertThrows(IllegalArgumentException.class, () -> trial.consume(page.toString()));
        page.add("items", new JsonArray());
        trial.consume(page.toString());
        trial.sync();
        assertEquals("0", sent.get(1).get("afterSequence").getAsString());
        assertEquals(0, refresh.get());
    }

    @Test public void validateWholePageBeforeAdvancing() {
        start(Type.DIRECT);
        for (String bad : List.of("0", "1", "02", "9223372036854775808")) {
            var copy = page.deepCopy();
            copy.getAsJsonArray("items").get(1).getAsJsonObject().addProperty("sequence", bad);
            assertThrows(IllegalArgumentException.class, () -> trial.consume(copy.toString()));
        }
        var duplicate = page.deepCopy();
        var rows = duplicate.getAsJsonArray("items");
        rows.get(1).getAsJsonObject().add("id", rows.get(0).getAsJsonObject().get("id"));
        assertThrows(IllegalArgumentException.class, () -> trial.consume(duplicate.toString()));
        assertEquals(0, refresh.get());
        var items = page.getAsJsonArray("items");
        items.remove(1);
        trial.consume(page.toString());
        assertEquals(1, refresh.get());
    }

    @Test public void readPairSharesRevisionAndDeliveryIsExcluded() {
        start(Type.DIRECT);
        var replay = lab.realtime(refresh::incrementAndGet);
        replay.bindSubscribed(text -> sent.add(JsonParser.parseString(text).getAsJsonObject()));
        for (int i=0; i<2; i++) for (var event : vectors.getAsJsonArray("wss-vector")) {
            String text = event.toString();
            boolean consumed = trial.consume(text);
            assertEquals("DELIVERY_CONFIRMED".equals(event.getAsJsonObject().get("kind").getAsString()), consumed);
            if (!consumed) replay.replay(text);
        }
        replay.sync();
        assertEquals(1, refresh.get());
        assertEquals("2", sent.get(2).get("afterRead").getAsString());
        assertEquals("0", sent.get(2).get("afterDelivery").getAsString());
    }

    @Test public void receiptTimesRemainIndependent() {
        for (String name : List.of("unknown-receipt","read-before-ack","receipt-vector")) {
            var data = vectors.getAsJsonObject(name);
            var receipt = new LabTransport.Receipt(LabTransport.id(data,"messageId"), data);
            assertEquals(name.equals("receipt-vector"), receipt.deliveredAt != null);
            assertEquals(!name.equals("unknown-receipt"), receipt.readAt != null);
        }
    }
}
