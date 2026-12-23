package com.nexa.chat.feature.messaging.v4;

import com.google.gson.*;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Scope;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.Executor;
import java.util.function.*;
import okhttp3.*;

/** Serial owner. Supply only the foreground session's scoped client and verified origin. */
public final class V4Http implements AutoCloseable {
    final Scope owner;
    private final Supplier<Scope> current;
    private final Call.Factory client;
    private final HttpUrl origin;
    private final Executor main;
    private final Runnable retired;
    private final Set<Call> calls = new HashSet<>();
    private boolean closed;

    public V4Http(Scope owner, Supplier<Scope> current, Call.Factory client, HttpUrl origin,
                  Executor main, Runnable retired) {
        if (!origin.isHttps() || !origin.encodedPath().equals("/") || origin.query()!=null
                || origin.fragment()!=null || !origin.username().isEmpty() || !origin.password().isEmpty())
            throw new IllegalArgumentException("HTTPS origin required");
        this.owner = Objects.requireNonNull(owner);
        this.current = current;
        this.client = client;
        this.origin = origin;
        this.main = main;
        this.retired = retired;
    }

    boolean live() {
        if (!closed && !owner.equals(current.get())) close();
        return !closed;
    }

    Request.Builder request(String path) {
        return new Request.Builder().url(origin.newBuilder().encodedPath("/api/v1/users/me/"+path).build())
                .header("Accept","application/json").header("Cache-Control","no-store");
    }

    // A lost PUT response can be replayed once with the identical immutable request.
    Runnable send(Request request, BooleanSupplier valid, BiConsumer<Integer,JsonObject> callback) {
        class Exchange implements Callback, Runnable {
            Call pending;
            boolean replay;
            void start() {
                if (!live() || !valid.getAsBoolean()) return;
                pending = client.newCall(request);
                calls.add(pending);
                pending.enqueue(this);
            }
            public void run() {
                if (pending != null && calls.remove(pending)) pending.cancel();
                pending = null;
            }
            public void onFailure(Call call, IOException failure) { finish(call,0,null); }
            public void onResponse(Call call, Response response) {
                try (response) {
                    int status = response.code();
                    if (status != 200) { finish(call,status,null); return; }
                    byte[] bytes = response.peekBody(1048577).bytes();
                    if (bytes.length > 1048576) throw new IllegalArgumentException();
                    finish(call,status,JsonParser.parseString(new String(bytes,
                            java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject());
                } catch (IOException lost) { finish(call,0,null); }
                catch (RuntimeException malformed) { finish(call,-1,null); }
            }
            void finish(Call call,int status,JsonObject body) {
                main.execute(() -> {
                    if (!calls.remove(call) || pending != call || !live() || !valid.getAsBoolean()) return;
                    pending = null;
                    if (status == 401) { close(); retired.run(); return; }
                    if (!replay && request.method().equals("PUT") && (status == 0 || status == 503)) {
                        replay = true;
                        start();
                        return;
                    }
                    callback.accept(status,body);
                });
            }
        }
        Exchange exchange = new Exchange();
        exchange.start();
        return exchange;
    }

    static void require(boolean ok) { if (!ok) throw new IllegalArgumentException("Invalid V4 response"); }
    static UUID id(JsonObject obj,String field) {
        JsonPrimitive v = obj.getAsJsonPrimitive(field);
        require(v.isString());
        UUID id = UUID.fromString(v.getAsString());
        require(id.toString().equalsIgnoreCase(v.getAsString()));
        return id;
    }
    static boolean flag(JsonObject obj,String field) {
        JsonPrimitive v = obj.getAsJsonPrimitive(field);
        require(v.isBoolean());
        return v.getAsBoolean();
    }
    static long revision(JsonObject obj) {
        JsonPrimitive v = obj.getAsJsonPrimitive("revision");
        require(v.isNumber() && v.getAsString().matches("0|[1-9][0-9]{0,18}"));
        return Long.parseLong(v.getAsString());
    }

    @Override public void close() {
        closed = true;
        for (Call call : calls) call.cancel();
        calls.clear();
    }
}
