package com.nexa.chat.feature.messaging.v4;

import androidx.annotation.WorkerThread;
import com.google.gson.*;
import com.nexa.chat.BuildConfig;
import com.nexa.chat.feature.auth.session.ForegroundAuthSession;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Scope;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxWire;
import java.io.IOException;
import java.util.Arrays;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import okhttp3.*;

/** Private, session-bound transport. Discover and perform all HTTP on the caller's worker.
 * Recreate on session change. No saved codes, automatic requests or profile fallback. */
public final class PersonalQrTransport implements Package2Ports.Identity, QrInvitationAdapter.Verifier, AutoCloseable {
    private static final String PATH = "/api/v1/identity-codes";
    private static final String CODE = "nexa[.]identity[.]v1[.][A-Za-z0-9_-]{43}";
    private final Scope owner;
    private final BooleanSupplier current;
    private final OkHttpClient http;
    private final HttpUrl origin;
    private volatile boolean enabled, closed;

    public static PersonalQrTransport attach(ForegroundAuthSession auth, Scope owner, OkHttpClient template) {
        if (!BuildConfig.DEBUG) throw new IllegalStateException("Private lab only");
        return new PersonalQrTransport(owner, () -> auth.serverSessionId(owner.account(), owner.epoch())
                .filter(owner.sessionId()::equals).isPresent(),
                auth.scopedHttpClient(template, owner.account(), owner.epoch()), HttpUrl.get(BuildConfig.AUTH_BASE_URL));
    }

    PersonalQrTransport(Scope owner, BooleanSupplier current, OkHttpClient http, HttpUrl origin) {
        if (!origin.isHttps() || !origin.username().isEmpty() || !origin.password().isEmpty()
                || origin.query()!=null || origin.fragment()!=null || !origin.encodedPath().equals("/"))
            throw new IllegalArgumentException("HTTPS origin required");
        this.owner = owner;
        this.current = current;
        this.http = http.newBuilder().cache(null).retryOnConnectionFailure(false)
                .followRedirects(false).followSslRedirects(false).build();
        this.origin = origin;
    }

    private boolean live() {
        if (!current.getAsBoolean()) close();
        return !closed;
    }
    @Override public boolean identityEnabled(Scope scope) { return owner.equals(scope) && live() && enabled; }
    @Override public boolean invitationsEnabled(Scope scope) { return identityEnabled(scope); }
    @Override public void close() { closed = true; enabled = false; }

    private JsonObject request(String method, String path, JsonObject body, int expected) throws IOException {
        if (!live()) throw new IOException();
        RequestBody data = body == null ? null : RequestBody.create(body.toString(), MediaType.get("application/json"));
        if (data == null && method.equals("POST")) data = RequestBody.create(new byte[0], null);
        Request req = new Request.Builder().url(origin.newBuilder().encodedPath(path).build())
                .header("Cache-Control","no-store").method(method,data).build();
        try (Response response = http.newCall(req).execute()) {
            if (response.code() == 401) close();
            if (!live() || response.code() != expected) throw new IOException();
            if (expected == 204) return null;
            if (response.body() == null || !response.body().source().request(1)
                    || response.body().source().request(65537)) throw new IOException();
            return JsonParser.parseString(response.body().string()).getAsJsonObject();
        }
    }

    @WorkerThread public synchronized boolean discover() {
        enabled = false;
        try {
            var caps = request("GET","/api/v1/capabilities",null,200);
            enabled = PremiumInboxWire.capabilities(caps.toString()).personalQr && live();
        } catch (IOException | RuntimeException ignored) { return false; }
        return identityEnabled(owner);
    }

    private static String text(JsonObject value, String key) throws IOException {
        if (!value.has(key) || !value.get(key).isJsonPrimitive() || !value.getAsJsonPrimitive(key).isString())
            throw new IOException();
        return value.get(key).getAsString();
    }
    private static long expiry(JsonObject value) throws IOException {
        var n = value.getAsJsonPrimitive("expiresAt");
        if (!n.isNumber() || !n.getAsString().matches("[1-9][0-9]*")) throw new IOException();
        long expiry = Long.parseLong(n.getAsString());
        if (expiry <= System.currentTimeMillis()) throw new IOException();
        return expiry;
    }

    @Override @WorkerThread public synchronized void issue(Scope scope, Display display) {
        if (!identityEnabled(scope)) return;
        try {
            JsonObject reply = request("POST",PATH,null,200);
            String code = text(reply,"opaque");
            long until = expiry(reply);
            if (reply.size()!=2 || !code.matches(CODE) || !identityEnabled(scope)) return;
            char[] chars = code.toCharArray();
            try { display.show(chars,until); } finally { Arrays.fill(chars,(char)0); }
        } catch (IOException | RuntimeException failure) { throw new IllegalStateException("Identity issuance failed"); }
    }

    @Override @WorkerThread public synchronized void revoke(Scope scope) {
        if (!identityEnabled(scope)) return;
        try { request("DELETE",PATH,null,204); }
        catch (IOException | RuntimeException failure) { throw new IllegalStateException("Identity revocation failed"); }
    }

    @Override @WorkerThread public QrInvitationAdapter.Identity verify(Scope scope, char[] code) {
        if (code == null) return null;
        try { return verify(scope,new String(code)); } finally { Arrays.fill(code,(char)0); }
    }

    @Override @WorkerThread public synchronized QrInvitationAdapter.Identity verify(Scope scope, String code) {
        if (!identityEnabled(scope) || code == null || !code.matches(CODE)) return null;
        try {
            var scan = new JsonObject();
            scan.addProperty("opaque",code);
            var verified = request("POST",PATH+"/verify",scan,200);
            String peer = text(verified,"peer");
            UUID id = UUID.fromString(peer);
            long until = expiry(verified);
            if (verified.size()!=2 || !id.toString().equals(peer) || id.equals(owner.account())
                    || !identityEnabled(scope)) return null;
            var preview = request("POST",PATH+"/preview",scan,200);
            if (preview.size()!=3 || !peer.equals(text(preview,"peer")) || expiry(preview)!=until
                    || !identityEnabled(scope)) return null;
            return new QrInvitationAdapter.Identity(id,until,text(preview,"displayName"));
        } catch (IOException | RuntimeException failure) { return null; }
    }

    @Override @WorkerThread public synchronized boolean invite(QrInvitationAdapter.Invitation invitation) {
        if (!identityEnabled(invitation.viewer) || invitation.verified.expiresAt <= System.currentTimeMillis())
            return false;
        var body = new JsonObject();
        body.addProperty("recipientId",invitation.verified.peer.toString());
        body.addProperty("operationId",invitation.operation.toString());
        try {
            var receipt = request("POST","/api/v1/contacts/friend-requests",body,200);
            return receipt.size()==2 && invitation.operation.toString().equals(text(receipt,"id"))
                    && "PENDING".equals(text(receipt,"status")) && identityEnabled(invitation.viewer);
        } catch (IOException | RuntimeException failure) { return false; }
    }
}
