package com.nexa.chat.feature.messaging.realtime;

import static org.junit.Assert.*;
import com.google.gson.*;
import com.nexa.chat.feature.groups.GroupsAccountScope;
import java.util.*;
import java.util.function.Consumer;
import okhttp3.*;
import com.nexa.chat.BuildConfig;

/** TV1 androidTest transport harness based on the published TV2 integration fixture. */
public class ComposerTransportFixture {
    public boolean fail;
    public ComposerTransportFixture(GroupsAccountScope account, UUID group) {
        if (!BuildConfig.DEBUG || !MessagingFeatures.GROUP || MessagingFeatures.MEDIA
                || MessagingFeatures.DIRECT_RETIREMENT) throw new AssertionError();
        this.account = account;
        this.group = group;
        this.user = account.userId();
        host = new GroupHostAdapter(account, group, integration());
    }
    final UUID user, session = UUID.randomUUID(), group;
    UUID period = UUID.randomUUID(), generation = UUID.randomUUID(), sub = UUID.randomUUID();


    final Queue<Runnable> ui = new ArrayDeque<>();
    final Queue<Request> requests = new ArrayDeque<>();
    final Queue<Consumer<GroupAuthorityResolver.Reply>> callbacks = new ArrayDeque<>();
    final List<Consumer<String>> sockets = new ArrayList<>();
    public final List<String> writes = new ArrayList<>();
    final GroupsAccountScope account;
    public final GroupHostAdapter host;
    private GroupIntegration integration() {
        return new GroupIntegration(account, session, HttpUrl.get("https://example.invalid/"),
            (request, callback) -> { requests.add(request); callbacks.add(callback); return () -> {}; },
            ui::add, receive -> {
                sockets.add(receive);
                return new GroupIntegration.Socket() {
                    public boolean send(String text) { return !fail && writes.add(text); }
                    public void close() {}
                };
            });
    }
    void flush() { while (!ui.isEmpty()) ui.remove().run(); }
    JsonObject object(Object... fields) {
        var o = new JsonObject();
        for (int i=0;i<fields.length;i+=2) {
            Object v = fields[i+1];
            String key = (String) fields[i];
            if (v instanceof JsonElement) o.add(key,(JsonElement)v);
            else if (v instanceof Integer) o.addProperty(key,(Integer)v);
            else if (v instanceof Boolean) o.addProperty(key,(Boolean)v);
            else o.addProperty(key,v.toString());
        }
        return o;
    }
    JsonObject authority() {
        return object("accountId",user,"conversationId",group,"sessionId",session,"membershipPeriodId",period,
                "membershipGeneration",period,"visibilityRevision","3","eligibilityEpoch","1","status","ACTIVE",
                "role","MEMBER","firstVisibleSequence","4","historyAvailable",true);
    }
    JsonObject row(int n) {
        return object("messageId",new UUID(1,n),"conversationId",group,"senderUserId",user,
                "serverSequence",String.valueOf(n),"createdAt","2026-12-15T00:00:00Z","messageType","TEXT","body","hi");
    }
    JsonObject envelope(String type) {
        return object("type",type,"schemaVersion",1,"conversationId",group,"connectionGeneration",generation,"subscriptionId",sub);
    }
    void frame(JsonObject event) { sockets.get(sockets.size()-1).accept(event.toString()); flush(); }
    void reply(int code, JsonObject body) {
        requests.remove(); callbacks.remove().accept(new GroupAuthorityResolver.Reply(code,body)); flush();
    }
    public void ready() {
        assertTrue(requests.element().url().encodedPath().endsWith("membership-authority"));
        reply(200,authority());

        frame(object("type","connection.ready","schemaVersion",1,"connectionGeneration",generation,"authenticatedUserId",user));
        assertEquals("1",requests.element().header("X-Nexa-Retirement"));
    }
    public void subscribed() {
        reply(201,object("connectionGeneration",generation,"subscriptionId",sub));
        assertTrue(requests.element().url().encodedPath().endsWith("/messages"));
    }
    void history(JsonElement cursor) {
        var items = new JsonArray(); items.add(row(5)); items.add(row(4));
        reply(200,object("items",items,"nextCursor",cursor));
    }
    public void reconcile() { history(JsonNull.INSTANCE); reply(200, authority()); }
    public void membership(UUID verifiedPeriod) { period = verifiedPeriod; }

    public void ack() {
        UUID key = UUID.fromString(JsonParser.parseString(writes.get(0)).getAsJsonObject()
                .getAsJsonObject("payload").get("clientMessageId").getAsString());
        JsonObject ack = envelope("group.message.ack");
        ack.add("payload", object("messageId", UUID.randomUUID(), "clientMessageId", key,
                "persisted", true, "serverSequence", "7"));
        frame(ack);
    }

    public void disconnect() {
        sockets.get(sockets.size() - 1).accept(null);
        flush();
    }

    public void retire() {
        var event = envelope("subscription.retired");
        event.addProperty("membershipPeriodId", period.toString());
        event.addProperty("visibilityRevision", "3");
        event.addProperty("code", "NOT_FOUND");
        frame(event);
    }
}
