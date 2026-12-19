package com.nexa.chat.feature.auth.session;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxWire.Capabilities;
import java.io.IOException;
import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.Duration;
import java.util.Arrays;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import okhttp3.*;
import okio.BufferedSink;

/** Main-thread adapter owned by one verified foreground session. No proof leaves this exchange. */
public final class PasswordChange {
    public enum Result { CHANGED, INVALID, REJECTED, SIGN_IN_REQUIRED, RATE_LIMITED, UNAVAILABLE, UNKNOWN }
    private final OkHttpClient http;
    private final HttpUrl origin;
    private final BooleanSupplier live;
    private final Executor main;
    private final Runnable logout;
    private final Clock clock;
    interface Delay { boolean post(Runnable task, long millis); }
    private final Delay delay;
    private Call pending;
    private char[] replacement;
    private Consumer<Result> complete;
    private boolean retired;

    PasswordChange(OkHttpClient http, HttpUrl origin, BooleanSupplier live, Executor main,
                   Runnable logout, Clock clock, Delay delay) {
        if (!origin.isHttps() || origin.query()!=null || origin.fragment()!=null
                || !origin.username().isEmpty() || !origin.password().isEmpty()
                || !origin.encodedPath().equals("/")) throw new IllegalArgumentException("HTTPS origin required");
        this.http = http;
        this.origin = origin;
        this.live = live;
        this.main = main;
        this.logout = logout;
        this.clock = clock;
        this.delay = delay;
    }

    static boolean valid(char[] value) {
        if (value == null || value.length == 0 || value.length > 72) return false;
        boolean blank = true;
        for (char c : value) if (!Character.isWhitespace(c)) { blank = false; break; }
        if (blank) return false;
        try {
            var bytes = StandardCharsets.UTF_8.newEncoder().encode(CharBuffer.wrap(value));
            boolean ok = bytes.remaining() <= 72;
            if (bytes.hasArray()) Arrays.fill(bytes.array(),(byte)0);
            return ok;
        } catch (java.nio.charset.CharacterCodingException invalid) { return false; }
    }

    /** Consumes and wipes both input arrays even when disabled or already in flight. */
    public boolean submit(Capabilities caps, char[] current, char[] next, Consumer<Result> callback) {
        try {
            if (retired || pending!=null || caps==null || !caps.passwordChange || !live.getAsBoolean()
                    || callback==null) return false;
            if (!valid(current) || !valid(next) || Arrays.equals(current,next)) {
                callback.accept(Result.INVALID);
                return false;
            }
            complete = callback;
            replacement = next.clone();
            var body = new JsonObject();
            body.addProperty("purpose","PASSWORD_CHANGE");
            body.addProperty("password",new String(current));
            send(body,false);
            return true;
        } finally {
            if (current!=null) Arrays.fill(current,'\0');
            if (next!=null) Arrays.fill(next,'\0');
        }
    }

    private static final class PrivateBody extends RequestBody {
        final byte[] data;
        private volatile boolean writeStarted;
        PrivateBody(JsonObject body) { data = body.toString().getBytes(StandardCharsets.UTF_8); }
        @Override public MediaType contentType() { return MediaType.get("application/json"); }
        @Override public boolean isOneShot() { return true; }
        @Override public long contentLength() { return data.length; }
        @Override public void writeTo(BufferedSink sink) throws IOException {
            writeStarted = true;
            try { sink.write(data); } finally { clear(); }
        }
        void clear() { Arrays.fill(data,(byte)0); }
    }

    private void send(JsonObject body, boolean change) {
        var data = new PrivateBody(body);
        String path = change ? "/api/v1/users/me/password" : "/api/v1/auth/reauth";
        var request = new Request.Builder().url(origin.newBuilder().encodedPath(path).build())
                .header("Cache-Control","no-store").post(data).build();
        pending = http.newCall(request);
        pending.enqueue(new Callback() {
            public void onFailure(Call call, IOException failure) {
                data.clear();
                // DNS/TLS/connect failure before any mutation body was offered is recoverable.
                // Once writing begins, even a partial failure has an uncertain outcome.
                boolean mayHaveChanged = change && data.writeStarted;
                main.execute(() -> finish(call,mayHaveChanged,0,null));
            }
            public void onResponse(Call call, Response response) {
                data.clear();
                int status = response.code();
                try (response) {
                    JsonObject json = (status==200 && !change || status==401)
                            ? JsonParser.parseString(response.peekBody(4096).string()).getAsJsonObject() : null;
                    main.execute(() -> received(call,change,status,json));
                } catch (IOException | RuntimeException invalid) {
                    main.execute(() -> finish(call,change,status==401 ? 401 : 0,null));
                }
            }
        });
    }

    private static final long PROOF_SECONDS = 300;

    private static Instant expiry(JsonObject body) {
        try {
            var proof = body.getAsJsonPrimitive("proof");
            var expiry = body.getAsJsonPrimitive("expiresAt");
            if (body.size()!=2 || !proof.isString() || !expiry.isString()
                    || !proof.getAsString().matches("pc1_[A-Za-z0-9_-]{43}")) return null;
            return Instant.parse(expiry.getAsString());
        } catch (RuntimeException malformed) { return null; }
    }

    static boolean issued(JsonObject body, Instant now) {
        Instant end = expiry(body);
        return end != null && end.isAfter(now) && !end.isAfter(now.plusSeconds(PROOF_SECONDS));
    }

    private void received(Call call, boolean change, int status, JsonObject body) {
        if (call!=pending || retired) return;
        if (!live.getAsBoolean()) { retire(); return; }
        if (!change && status==200) {
            Instant end = expiry(body);
            Instant latest = clock.instant().plusSeconds(PROOF_SECONDS);
            // TV3 issues against the database clock. If it leads this device by a fraction
            // of a second, wait once for the original window. Never extend expiresAt,
            // replay reauth, or dispatch until finish rechecks the live owner and deadline.
            if (end!=null && end.isAfter(latest) && end.isBefore(latest.plusSeconds(1))) {
                long millis = (Duration.between(latest,end).toNanos()+999_999L)/1_000_000L;
                if (!delay.post(() -> finish(call,false,status,body),millis))
                    finish(call,false,0,null);
                return;
            }
        }
        finish(call,change,status,body);
    }

    private void finish(Call call, boolean change, int status, JsonObject body) {
        if (call!=pending || retired) return;
        if (!live.getAsBoolean()) { retire(); return; }
        if (!change && status==200 && issued(body,clock.instant())) {
            var next = new JsonObject();
            next.add("proof",body.get("proof"));
            next.addProperty("newPassword",new String(replacement));
            wipe();
            send(next,true);
            return;
        }
        Result result;
        if (change && status==204) result = Result.CHANGED;
        else if (status==400) result = Result.INVALID;
        else if (status==429) result = Result.RATE_LIMITED;
        else if (status==401) result = body!=null && new com.google.gson.JsonPrimitive("INVALID_CREDENTIALS")
                .equals(body.get("code")) ? Result.REJECTED : Result.SIGN_IN_REQUIRED;
        else if (status==503 || !change) result = Result.UNAVAILABLE;
        else result = Result.UNKNOWN;
        var callback = complete;
        pending = null;
        complete = null;
        wipe();
        // A lost mutation response must be reconciled by a fresh login, even if the
        // originating dialog has already closed. Only this verified session owns logout.
        if (result==Result.CHANGED || result==Result.SIGN_IN_REQUIRED || result==Result.UNKNOWN) {
            retired = true;
            logout.run();
        }
        callback.accept(result);
    }

    private void wipe() {
        if (replacement!=null) Arrays.fill(replacement,'\0');
        replacement = null;
    }

    void retire() {
        retired = true;
        if (pending!=null) pending.cancel();
        pending = null;
        complete = null;
        wipe();
    }
}
