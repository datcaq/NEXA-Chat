package com.nexa.chat.feature.messaging.v4;

import com.google.gson.*;
import com.nexa.chat.BuildConfig;
import com.nexa.chat.feature.auth.session.ForegroundAuthSession;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Scope;
import java.io.IOException;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.function.*;
import okhttp3.*;

/**
 * One main-thread owner per image slot or invitation flow. Invalidate before
 * refetch on SUMMARY_CHANGED, resume, reconnect or loss of disclosure.
 * Never retain a bitmap or a QR in persistent storage.
 */
public final class PrivateProjection implements AutoCloseable {
    private final OkHttpClient client;
    private final HttpUrl origin;
    private final BooleanSupplier current;
    private final Executor main;
    private final Runnable clear;
    private final IntConsumer error;
    private final boolean avatars, qr;
    private Call pending;
    private long generation;
    private boolean closed;

    public static PrivateProjection attach(ForegroundAuthSession auth, Scope scope, OkHttpClient template,
            HttpUrl origin, BooleanSupplier currentLineage, Executor main, Runnable clear, IntConsumer error) {
        if (!BuildConfig.DEBUG || !(BuildConfig.STAGE_GROUP_QR || BuildConfig.STAGE_PEER_AVATAR))
            throw new IllegalStateException("Disabled");
        return new PrivateProjection(auth.scopedHttpClient(template, scope.account(), scope.epoch()), origin,
                () -> auth.serverSessionId(scope.account(), scope.epoch()).filter(scope.sessionId()::equals)
                        .isPresent() && currentLineage.getAsBoolean(), main, clear, error,
                BuildConfig.STAGE_PEER_AVATAR, BuildConfig.STAGE_GROUP_QR);
    }

    PrivateProjection(OkHttpClient client, HttpUrl origin, BooleanSupplier current, Executor main,
                      Runnable clear, IntConsumer error, boolean avatars, boolean qr) {
        if (!origin.isHttps() || !origin.username().isEmpty() || !origin.password().isEmpty()
                || origin.query()!=null || origin.fragment()!=null || !origin.encodedPath().equals("/"))
            throw new IllegalArgumentException("HTTPS origin required");
        this.client = client.newBuilder().cache(null).followRedirects(false).followSslRedirects(false)
                .retryOnConnectionFailure(false).build();
        this.origin = origin;
        this.current = current;
        this.main = main;
        this.clear = clear;
        this.error = error;
        this.avatars = avatars;
        this.qr = qr;
    }

    public void invalidate() {
        generation++;
        if (pending != null) pending.cancel();
        pending = null;
        clear.run();
    }

    @Override public void close() { closed = true; invalidate(); }

    private Request.Builder request(String path) {
        return new Request.Builder().url(origin.newBuilder().encodedPath("/api/v1/" + path).build())
                .header("Cache-Control","no-store");
    }

    private interface Decode<T> { T read(Response response) throws IOException; }

    private <T> void send(Request request, int success, Decode<T> decode, Consumer<T> receive) {
        invalidate();
        if (closed || !current.getAsBoolean()) return;
        long ticket = generation;
        pending = client.newCall(request);
        pending.enqueue(new Callback() {
            void finish(int status, T value) {
                main.execute(() -> {
                    if (closed || ticket != generation) return;
                    pending = null;
                    if (!current.getAsBoolean()) { invalidate(); return; }
                    if (status == success) receive.accept(value);
                    else error.accept(status);
                });
            }
            public void onFailure(Call call, IOException failure) { finish(0,null); }
            public void onResponse(Call call, Response response) {
                T value;
                int code = response.code();
                try (Response ignored = response) {
                    value = code == success ? decode.read(response) : null;
                } catch (IOException | RuntimeException malformed) { finish(0,null); return; }
                finish(code,value);
            }
        });
    }

    public void avatar(String ref, Consumer<byte[]> receive) {
        if (!avatars || ref == null || !ref.matches("[A-Za-z0-9_-]{64}")) { invalidate(); return; }
        send(request("contacts/avatars/"+ref).header("X-Nexa-Peer-Avatar","1").build(),200,r -> {
            String mime = r.header("Content-Type","");
            if (!r.cacheControl().noStore() || !(mime.equals("image/png") || mime.equals("image/jpeg")))
                throw new IOException();
            byte[] bytes = r.peekBody(2097153).bytes();
            if (bytes.length == 0 || bytes.length > 2097152) throw new IOException();
            return bytes;
        }, receive);
    }

    public static final class Preview {
        public final UUID groupId;
        public final String title;
        public final Instant expiresAt;
        private final String opaque;
        private final PrivateProjection owner;
        private final long ticket;
        private Preview(PrivateProjection owner, long ticket, String opaque, JsonObject body) {
            this.owner = owner;
            this.ticket = ticket;
            this.opaque = opaque;
            groupId = uuid(text(body,"groupId"));
            title = text(body,"title");
            expiresAt = Instant.parse(text(body,"expiresAt"));
        }
    }

    private static UUID uuid(String raw) {
        if (raw == null || !raw.matches("[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}"))
            throw new IllegalArgumentException("Invalid identifier");
        return UUID.fromString(raw);
    }

    private static String text(JsonObject body, String name) {
        JsonPrimitive value = body.getAsJsonPrimitive(name);
        if (!value.isString()) throw new IllegalArgumentException();
        return value.getAsString();
    }

    private Request post(String path, UUID period, UUID operation, String opaque) {
        if (!qr) throw new IllegalStateException("Disabled");
        var builder = request(path);
        if (period != null) builder.header("X-Membership-Period",period.toString());
        var body = new JsonObject();
        if (operation != null) body.addProperty("operationId",operation.toString());
        if (opaque != null) body.addProperty("opaque",uuid(opaque).toString());
        return builder.post(RequestBody.create(body.toString(),MediaType.get("application/json"))).build();
    }

    private static JsonObject json(Response response) throws IOException {
        byte[] bytes = response.peekBody(65537).bytes();
        if (bytes.length > 65536) throw new IOException();
        return JsonParser.parseString(new String(bytes,java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
    }

    private String owner(UUID group, UUID invite, UUID period) {
        java.util.Objects.requireNonNull(period);
        return "groups/"+group.toString()+"/invitations/"+invite.toString()+"/qr/";
    }

    /** Supply previous only for refresh. On ambiguous failure reuse the same operation and input. */
    public void issueOrRefresh(UUID group, UUID invite, UUID period, UUID operation, String previous,
                               BiConsumer<String,Instant> display) {
        var path = owner(group,invite,period) + (previous == null ? "issue" : "refresh");
        send(post(path,period,java.util.Objects.requireNonNull(operation),previous),200,r -> {
            var body = json(r);
            String opaque = uuid(text(body,"opaque")).toString();
            Instant expiry = Instant.parse(text(body,"expiresAt"));
            return (Runnable) () -> display.accept(opaque,expiry);
        }, Runnable::run);
    }

    public void revoke(UUID group, UUID invite, UUID period, String opaque, Runnable done) {
        send(post(owner(group,invite,period)+"revoke",period,null,uuid(opaque).toString()),
                204,r -> true, ignored -> done.run());
    }

    public void preview(String opaque, Consumer<Preview> show) {
        if (!qr || closed || !current.getAsBoolean()) { invalidate(); return; }
        try { uuid(opaque); }
        catch (IllegalArgumentException invalid) { invalidate(); throw invalid; }
        long ticket = generation + 1;
        send(post("group-invitations/qr/preview",null,null,uuid(opaque).toString()),200,
                r -> new Preview(this,ticket,opaque,json(r)),show);
    }

    /** Only from an explicit confirmation. Refetch membership and Inbox before entering. */
    public void confirm(Preview preview, BiConsumer<UUID,UUID> refetch) {
        if (preview.owner != this || preview.ticket != generation)
            throw new IllegalStateException("Stale preview");
        if (!Instant.now().isBefore(preview.expiresAt)) {
            invalidate();
            throw new IllegalStateException("Preview expired");
        }
        send(post("group-invitations/qr/confirm",null,null,preview.opaque),200,r -> {
            var body = json(r);
            if (!preview.groupId.equals(uuid(text(body,"groupId")))) throw new IOException();
            return uuid(text(body,"invitationId"));
        }, id -> refetch.accept(preview.groupId,id));
    }
}
