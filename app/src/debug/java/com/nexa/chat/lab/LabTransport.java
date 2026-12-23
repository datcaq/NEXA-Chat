package com.nexa.chat.lab;

import com.nexa.chat.feature.messaging.inbox.DirectReceiptClient.State;
import com.google.gson.*;
import com.nexa.chat.feature.auth.session.ForegroundAuthSession;
import com.nexa.chat.feature.messaging.advanced.ChatAdmission;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Type;

import java.io.IOException;
import java.math.BigInteger;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import okhttp3.*;

/** Debug only. One disposable admission. Run blocking methods on a worker and close on retirement. */
public final class LabTransport implements AutoCloseable {
    final ChatAdmission scope;
    final HttpUrl origin;
    final boolean trial;
    final OkHttpClient client;
    private final BooleanSupplier active;
    private final Set<Call> calls = Collections.newSetFromMap(new ConcurrentHashMap<>());
    private volatile boolean closed;
    private LabSocket socket;
    private final List<Runnable> retirement = new ArrayList<>();

    void onClose(Runnable action) {
        synchronized (this) {
            if (!closed) {
                retirement.add(action);
                return;
            }
        }
        action.run();
    }

    enum Environment { ISOLATED, SERVING, UNSUPPORTED }

    static Environment environment(HttpUrl origin) {
        if (!origin.isHttps() || !origin.encodedPath().equals("/") || !origin.username().isEmpty()
                || !origin.password().isEmpty() || origin.query() != null || origin.fragment() != null
                || !Arrays.asList("10.0.2.2", "127.0.0.1", "localhost").contains(origin.host()))
            return Environment.UNSUPPORTED;
        switch (origin.port()) {
            case 30443: case 30444: case 30445:
            case 31443: case 31444: case 31445:
            case 33443: case 33444: case 33445: return Environment.ISOLATED;
            case 32443: case 32444: case 32445:
            case 34443: case 34444: case 34445: return Environment.SERVING;
            default: return Environment.UNSUPPORTED;
        }
    }

    public static LabTransport disposable(boolean optedIn, HttpUrl origin, ForegroundAuthSession auth,
            ChatAdmission scope, Supplier<ChatAdmission> current) {
        require(com.nexa.chat.BuildConfig.DEBUG && com.nexa.chat.BuildConfig.STAGE_DISPOSABLE_LAB
                && optedIn && environment(origin) == Environment.ISOLATED && auth != null);
        var session = scope.session;
        BooleanSupplier active = () -> current.get() == scope && auth.serverSessionId(
                session.account(), session.epoch()).filter(session.sessionId()::equals).isPresent();
        require(active.getAsBoolean());
        var transport = new LabTransport(origin, auth.scopedHttpClient(new OkHttpClient(),
                session.account(), session.epoch()), scope, active);
        var subscription = auth.sessions().observe(Runnable::run, ignored -> {
            if (!active.getAsBoolean()) transport.close();
        });
        transport.onClose(subscription::close);
        return transport;
    }

    LabTransport(HttpUrl origin, OkHttpClient client, ChatAdmission scope, BooleanSupplier active) {
        this(origin, client, scope, active, com.nexa.chat.BuildConfig.PREMIUM_WIRE_TRIAL
                && com.nexa.chat.BuildConfig.STAGE_DISPOSABLE_LAB && WireTrial.allowed(origin));
    }

    LabTransport(HttpUrl origin, OkHttpClient client, ChatAdmission scope, BooleanSupplier active, boolean trial) {
        require(!trial || WireTrial.allowed(origin));
        this.trial = trial;
        this.origin = origin;
        this.scope = scope;
        this.active = active;
        this.client = client.newBuilder().followRedirects(false).followSslRedirects(false)
                .retryOnConnectionFailure(false).addInterceptor(chain -> {
                    check();
                    return chain.proceed(chain.request());
                }).addNetworkInterceptor(chain -> {
                    check();
                    return chain.proceed(chain.request());
                }).build();
    }

    public synchronized LabSocket realtime(Runnable refetchInbox) {
        require(current() && socket == null);
        return socket = new LabSocket(this, refetchInbox);
    }

    public boolean current() {
        if (!closed && !active.getAsBoolean()) close();
        return !closed;
    }

    void check() throws IOException {
        if (!current()) {
            close();
            throw new IOException("Lab admission retired");
        }
    }

    @Override public void close() {
        List<Runnable> cleanup;
        synchronized (this) {
            if (closed) return;
            closed = true;
            cleanup = new ArrayList<>(retirement);
            retirement.clear();
        }
        for (Call call : calls) call.cancel();
        if (socket != null) socket.close();
        for (Runnable action : cleanup) action.run();
    }

    static void require(boolean ok) {
        if (!ok) throw new IllegalArgumentException("Invalid lab data");
    }

    static String string(JsonObject obj, String key) {
        var v = obj.get(key);
        require(v != null && v.isJsonPrimitive() && v.getAsJsonPrimitive().isString());
        return v.getAsString();
    }

    static void fields(JsonObject obj, String... names) {
        require(obj.size() == names.length);
        for (String key : names) require(obj.has(key));
    }

    static UUID id(JsonObject obj, String key) {
        String raw = string(obj, key);
        UUID value = UUID.fromString(raw);
        require(value.toString().equalsIgnoreCase(raw));
        return value;
    }

    static BigInteger decimal(JsonObject obj, String key) {
        String value = string(obj, key);
        require(value.matches("0|[1-9][0-9]*"));
        return new BigInteger(value);
    }

    static Instant timestamp(JsonObject obj, String key) {
        return obj.get(key).isJsonNull() ? null : Instant.parse(string(obj, key));
    }

    Request.Builder resource(String suffix) {
        require(trial && current());
        boolean group = scope.type == Type.GROUP;
        String root = group ? "api/v1/groups/" : "api/v1/conversations/";
        return new Request.Builder().url(origin + root + scope.conversation + "/" + suffix)
                .header(group ? "X-Membership-Period" : "X-Direct-Authority", scope.lineage.toString())
                .header("X-Visibility-Revision", Long.toString(scope.visibility));
    }

    Request.Builder projection(UUID message, String suffix, String isolatedPath) {
        require(message != null);
        return trial ? resource("messages/" + message + "/" + suffix) : route(isolatedPath);
    }

    Request.Builder route(String suffix) {
        return new Request.Builder().url(origin + "api/lab/v3/" + scope.conversation + "/"
                + scope.lineage + "/" + scope.visibility + "/" + suffix);
    }

    static RequestBody json(JsonObject obj) {
        return RequestBody.create(obj.toString(), MediaType.get("application/json"));
    }

    static final RequestBody EMPTY = RequestBody.create(new byte[0], null);

    public static final class Failure extends IOException {
        public final int status;
        Failure(int code) { super("Lab HTTP " + code); status = code; }
    }

    byte[] execute(Request.Builder request, int status, String mime, int limit) throws IOException {
        Call call = client.newCall(request.build());
        calls.add(call);
        try {
            check();
            try (Response response = call.execute()) {
                check();
                if (response.code() != status) {
                    int code = response.code();
                    if (code == 401 || code == 403 || code == 409 && membershipChanged(response)) close();
                    throw new Failure(code);
                }
                if (status == 204) return new byte[0];
                ResponseBody body = response.body();
                MediaType type = body.contentType();
                if (type == null || !mime.equals(type.type() + "/" + type.subtype())
                        || body.contentLength() > limit || body.source().request(limit + 1L))
                    throw new IOException("Unexpected lab response");
                byte[] bytes = body.bytes();
                check();
                return bytes;
            }
        } finally {
            calls.remove(call);
        }
    }

    private static boolean membershipChanged(Response response) throws IOException {
        try (ResponseBody error = response.peekBody(4096)) {
            var obj = JsonParser.parseString(error.string()).getAsJsonObject();
            return "MEMBERSHIP_CHANGED".equals(string(obj, "code"));
        } catch (RuntimeException malformed) {
            return false;
        }
    }

    JsonElement result(Request.Builder request, int status) throws IOException {
        return JsonParser.parseString(new String(execute(request, status, "application/json", 65536),
                java.nio.charset.StandardCharsets.UTF_8));
    }

    JsonObject object(Request.Builder request) throws IOException {
        return result(request, 200).getAsJsonObject();
    }

    public void acknowledgeReceived(UUID message) throws IOException {
        require(scope.type == Type.DIRECT && message != null);
        execute(projection(message, "delivery", "delivery/" + message).put(EMPTY), 204, null, 0);
    }

    public static final class Receipt {
        public final UUID messageId;
        public final Instant deliveredAt, readAt;

        Receipt(UUID message, JsonObject obj) {
            fields(obj, "messageId", "deliveredAt", "readAt");
            messageId = id(obj, "messageId");
            require(messageId.equals(message));
            deliveredAt = timestamp(obj, "deliveredAt");
            readAt = timestamp(obj, "readAt");
        }
    }

    State receiptState(UUID message) {
        try {
            Receipt receipt = senderReceipt(message);
            check();
            if (receipt.readAt != null) return State.SEEN;
            return receipt.deliveredAt == null ? State.UNKNOWN : State.DELIVERED;
        } catch (IOException | RuntimeException unavailable) {
            return State.UNKNOWN;
        }
    }

    public Receipt senderReceipt(UUID message) throws IOException {
        require(scope.type == Type.DIRECT && message != null);
        return new Receipt(message, object(projection(message, "receipt", "history/" + message + "/receipt")));
    }
}
