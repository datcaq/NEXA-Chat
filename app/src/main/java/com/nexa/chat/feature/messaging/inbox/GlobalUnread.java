package com.nexa.chat.feature.messaging.inbox;

import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Scope;
import java.io.IOException;
import java.io.StringReader;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import java.util.function.Supplier;
import okhttp3.*;

/** Independent full-account projection. Confine public methods to the foreground owner. */
public final class GlobalUnread implements AutoCloseable {
    private final Scope expected;
    private final Supplier<Scope> current;
    private final Call.Factory client;
    private final Request request;
    private final Executor main;
    private Consumer<Long> observer = ignored -> {};
    private Long value;
    private boolean enabled, closed;
    private Call pending;

    public GlobalUnread(Call.Factory scoped, HttpUrl origin, Scope expected,
                        Supplier<Scope> current, Executor main) {
        if (!origin.isHttps() || !origin.encodedPath().equals("/") || origin.query()!=null
                || origin.fragment()!=null || !origin.username().isEmpty() || !origin.password().isEmpty())
            throw new IllegalArgumentException("HTTPS origin required");
        this.client = scoped;
        this.expected = Objects.requireNonNull(expected);
        this.current = current;
        this.main = main;
        request = new Request.Builder().url(origin.newBuilder().encodedPath("/api/v1/inbox/global-unread").build())
                .header("Accept","application/json").header("Cache-Control","no-store").build();
    }

    public void observe(Consumer<Long> listener) {
        if (!live()) { listener.accept(null); return; }
        observer = Objects.requireNonNull(listener);
        listener.accept(value());
    }

    private boolean live() {
        if (!closed && !expected.equals(current.get())) close();
        return !closed;
    }

    public Long value() { return live() ? value : null; }

    public void bind(PremiumInboxWire.Capabilities capabilities) {
        if (!live()) return;
        if (capabilities==null || !capabilities.globalUnread) { invalidate(); return; }
        enabled = true;
        refresh();
    }

    public void refresh() {
        if (!live() || !enabled) return;
        if (pending!=null) pending.cancel();
        pending = client.newCall(request);
        pending.enqueue(new Callback() {
            public void onFailure(Call call, IOException failure) { finish(call,null); }
            public void onResponse(Call call,Response response) {
                Long count = null;
                try (response) {
                    if (response.code()==200) {
                        byte[] bytes = response.peekBody(4097).bytes();
                        if (bytes.length<=4096)
                            count = parse(new String(bytes,java.nio.charset.StandardCharsets.UTF_8));
                    }
                } catch (IOException | RuntimeException invalid) { count = null; }
                finish(call,count);
            }
        });
    }

    static Long parse(String json) throws IOException {
        try (JsonReader reader = new JsonReader(new StringReader(json))) {
            reader.beginObject();
            if (!reader.hasNext() || !"unreadCount".equals(reader.nextName())) throw new IOException();
            Long count;
            if (reader.peek()==JsonToken.NULL) { reader.nextNull(); count=null; }
            else {
                if (reader.peek()!=JsonToken.NUMBER) throw new IOException();
                count = PremiumInboxWire.bigint(reader.nextString());
            }
            if (reader.hasNext()) throw new IOException();
            reader.endObject();
            if (reader.peek()!=JsonToken.END_DOCUMENT) throw new IOException();
            return count;
        } catch (RuntimeException invalid) { throw new IOException("Invalid unread count"); }
    }

    private void finish(Call call,Long next) {
        main.execute(() -> {
            if (!live() || pending!=call) return;
            pending = null;
            value = next;
            observer.accept(next);
        });
    }

    public void invalidate() {
        enabled = false;
        if (pending!=null) pending.cancel();
        pending = null;
        value = null;
        observer.accept(null);
    }

    @Override public void close() {
        if (closed) return;
        closed = true;
        invalidate();
        observer = ignored -> {};
    }
}
