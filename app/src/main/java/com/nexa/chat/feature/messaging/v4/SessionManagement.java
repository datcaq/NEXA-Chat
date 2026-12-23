package com.nexa.chat.feature.messaging.v4;

import com.google.gson.*;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxWire.Capabilities;
import java.time.Instant;
import java.util.*;
import java.util.function.*;
import static com.nexa.chat.feature.messaging.v4.V4Http.*;

/** One verified account. Selection requires an object from the latest authorized inventory. */
public final class SessionManagement implements AutoCloseable {
    public static final class Item {
        public final UUID id;
        public final Instant createdAt;
        public final boolean current;
        private Item(JsonObject obj) {
            require(obj.size()==4 && "ACTIVE".equals(obj.getAsJsonPrimitive("state").getAsString()));
            id = id(obj,"id");
            current = flag(obj,"current");
            createdAt = Instant.parse(obj.getAsJsonPrimitive("createdAt").getAsString());
        }
    }

    /** Attach to the existing verified session. The HTTP interceptor owns 401 retirement. */
    public static SessionManagement attach(com.nexa.chat.feature.auth.session.ForegroundAuthSession auth,
            com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Scope scope, okhttp3.OkHttpClient template,
            okhttp3.HttpUrl origin, Supplier<Capabilities> discovery, java.util.concurrent.Executor main,
            Consumer<Integer> error) {
        if (!com.nexa.chat.BuildConfig.DEBUG) throw new IllegalStateException("Disabled");
        var client = auth.scopedHttpClient(template,scope.account(),scope.epoch());
        var transport = new V4Http(scope, () -> auth.serverSessionId(scope.account(),scope.epoch())
                .filter(scope.sessionId()::equals).isPresent() ? scope : null,
                client,origin,main,() -> error.accept(401));
        return new SessionManagement(transport,discovery,auth::logout,error);
    }

    private final V4Http http;
    private final Supplier<Capabilities> discovery;
    private final Runnable retire;
    private final Consumer<Integer> error;
    private List<Item> items = Collections.emptyList();
    private Runnable cancel = () -> {};
    private boolean closed, deleting;
    private long generation;

    public SessionManagement(V4Http http, Supplier<Capabilities> discovery,
                             Runnable retire, Consumer<Integer> error) {
        this.http = http;
        this.discovery = discovery;
        this.retire = retire;
        this.error = error;
    }

    private boolean active(Capabilities caps) {
        return !closed && http.live() && caps != null && caps.sessions && discovery.get() == caps;
    }

    public boolean list(Consumer<List<Item>> receive) {
        var caps = discovery.get();
        if (deleting || !active(caps)) return false;
        cancel.run();
        items = Collections.emptyList();
        long ticket = ++generation;
        cancel = http.send(http.request("sessions").build(), () -> !closed && ticket == generation,
                (status,body) -> {
            if (!active(caps)) return;
            if (status != 200) { error.accept(status); return; }
            List<Item> result = new ArrayList<>();
            try {
                require(body.size()==1);
                Set<UUID> ids = new HashSet<>();
                for (JsonElement e : body.getAsJsonArray("items")) {
                    Item item = new Item(e.getAsJsonObject());
                    require(ids.add(item.id) && item.current == http.owner.sessionId().equals(item.id));
                    result.add(item);
                }
                require(ids.contains(http.owner.sessionId()));
            } catch (RuntimeException invalid) { error.accept(-1); return; }
            items = Collections.unmodifiableList(result);
            inventory = caps;
            receive.accept(items);
        });
        return true;
    }

    private Capabilities inventory;

    public boolean delete(Item selected, Runnable completed) {
        if (deleting || !active(inventory) || !items.contains(selected)) return false;
        items = Collections.emptyList();
        deleting = true;
        cancel = http.send(http.request("sessions/"+selected.id).delete().build(), () -> !closed,
                (status,body) -> {
            deleting = false;
            if (status == 204 && selected.current) { close(); retire.run(); return; }
            if (!active(inventory)) return;
            if (status == 204) completed.run();
            else error.accept(status);
        });
        return true;
    }

    @Override public void close() {
        closed = true;
        cancel.run();
        items = Collections.emptyList();
        inventory = null;
    }
}
