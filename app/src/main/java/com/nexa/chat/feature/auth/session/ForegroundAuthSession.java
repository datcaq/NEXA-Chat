package com.nexa.chat.feature.auth.session;

import android.os.Handler;
import androidx.annotation.Nullable;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import java.io.StringReader;
import java.util.HashSet;
import android.os.Looper;
import com.nexa.chat.BuildConfig;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import org.json.JSONObject;
import java.io.InputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/** Foreground-only Auth runtime. Verified authority may be retained in memory across configuration changes only. */
public final class ForegroundAuthSession implements AutoCloseable {
    public enum Result { SUCCESS, REJECTED, SESSION_REJECTED, TIMEOUT, UNAVAILABLE }
    private final URI base;
    private final LocalSessionRepository repository = new LocalSessionRepository();
    private final Handler owner = new Handler(Looper.getMainLooper());
    private final ExecutorService network = Executors.newFixedThreadPool(2);
    private volatile Verified active;
    private boolean pending;
    private boolean closed;

    public ForegroundAuthSession(String endpoint) {
        base = URI.create(endpoint);
        boolean local = BuildConfig.DEBUG && "http".equalsIgnoreCase(base.getScheme())
                && "127.0.0.1".equals(base.getHost());
        if ((!local && !"https".equalsIgnoreCase(base.getScheme())) || base.getHost() == null
                || base.getRawUserInfo() != null || base.getRawQuery() != null
                || base.getRawFragment() != null || !base.getPath().isEmpty()) {
            throw new IllegalArgumentException("Auth endpoint must be a trusted origin");
        }
        repository.logout(repository.currentSnapshot().getSessionEpoch());
    }

    public SessionRepository sessions() { return repository; }

    public boolean isCurrentScope(UUID user, UUID epoch) {
        return currentVerified(user, epoch) != null;
    }

    /** Server sid for correlation only. Recheck the local scope at callback admission. */
    public java.util.Optional<UUID> serverSessionId(UUID user, UUID epoch) {
        if (user == null || epoch == null) return java.util.Optional.empty();
        Verified verified = currentVerified(user, epoch);
        return verified == null ? java.util.Optional.empty() : java.util.Optional.of(verified.serverSessionId);
    }

    public static final class SelfProfile {
        public final UUID id;
        @Nullable public final String displayName;
        @Nullable public final String bio;
        /** Opaque metadata only. Never dereference this value from the presentation layer. */
        @Nullable public final String avatarUrl;
        public final boolean profileComplete;
        public final long version;

        private SelfProfile(UUID id, String name, String bio, String avatarUrl,
                            boolean complete, long version) {
            this.id = id;
            this.displayName = name;
            this.bio = bio;
            this.avatarUrl = avatarUrl;
            this.profileComplete = complete;
            this.version = version;
        }

        private static String nullableText(JsonReader in) throws IOException {
            if (in.peek() == JsonToken.NULL) {
                in.nextNull();
                return null;
            }
            if (in.peek() != JsonToken.STRING) throw new IOException("Invalid profile field");
            return in.nextString();
        }

        // Read tokens before any JSONObject coercion or floating-point conversion.
        public static SelfProfile parse(String json, UUID account) throws IOException {
            try (JsonReader in = new JsonReader(new StringReader(json))) {
                var fields = new HashSet<String>();
                String id = null, name = null, bio = null, avatar = null;
                Boolean complete = null;
                long version = -1;
                in.beginObject();
                while (in.hasNext()) {
                    String key = in.nextName();
                    if (!fields.add(key)) throw new IOException("Duplicate profile field");
                    switch (key) {
                        case "id": id = nullableText(in); break;
                        case "displayName": name = nullableText(in); break;
                        case "bio": bio = nullableText(in); break;
                        case "avatarUrl": avatar = nullableText(in); break;
                        case "profileComplete":
                            if (in.peek() != JsonToken.BOOLEAN) throw new IOException("Invalid completion flag");
                            complete = in.nextBoolean();
                            break;
                        case "version":
                            if (in.peek() != JsonToken.NUMBER) throw new IOException("Invalid profile version");
                            version = Long.parseLong(in.nextString());
                            break;
                        default: in.skipValue();
                    }
                }
                in.endObject();
                if (in.peek() != JsonToken.END_DOCUMENT || !account.toString().equals(id)
                        || !fields.contains("displayName") || !fields.contains("bio")
                        || !fields.contains("avatarUrl") || complete == null || version < 0) {
                    throw new IOException("Invalid self profile");
                }
                return new SelfProfile(account, name, bio, avatar, complete, version);
            } catch (IllegalStateException | NumberFormatException invalid) {
                throw new IOException("Malformed profile");
            }
        }
    }

    public java.util.Optional<SelfProfile> selfProfile(UUID user, UUID epoch) {
        Verified verified = currentVerified(user, epoch);
        return verified == null ? java.util.Optional.empty() : java.util.Optional.of(verified.profile);
    }

    /**
     * Transport-only access for one authenticated UUID/epoch. The token is read at dispatch and
     * cleared on logout. The caller supplies a client without custom retry interceptors.
     */
    public OkHttpClient scopedHttpClient(OkHttpClient template, UUID user, UUID epoch) {
        return ScopedAuthInterceptor.bind(template, HttpUrl.get(base.toString()), () -> {
            Verified verified = currentVerified(user, epoch);
            return verified == null ? null : verified.bearer;
        }, () -> {
            Verified rejected = currentVerified(user, epoch);
            if (rejected == null) return;
            rejected.rejected = true;
            owner.post(() -> {
                if (active == rejected
                        && repository.currentSnapshot().isAuthenticatedIn(epoch)) logout();
            });
        });
    }

    private Verified currentVerified(UUID user, UUID epoch) {
        Verified verified = active;
        SessionSnapshot latest = repository.currentSnapshot();
        return verified != null && !verified.rejected && user.equals(verified.userId) && Instant.now().isBefore(verified.expiry)
                && latest.isAuthenticatedIn(epoch) && user.equals(latest.getCurrentUserId())
                && active == verified ? verified : null;
    }

    public static final class ScopeExpired extends IOException {
        ScopeExpired() { super("Authenticated scope has expired"); }
    }

    /** Called only on the Activity owner thread. Server verification includes a fresh self read. */
    public void login(String phone, String password, Consumer<Result> callback) {
        if (closed || pending || active != null) return;
        pending = true;
        UUID original = repository.currentSnapshot().getSessionEpoch();
        network.execute(() -> {
            Verified verified;
            Result failure;
            try {
                verified = loginOnServer(phone, password);
                failure = Result.SUCCESS;
            } catch (Rejected rejected) {
                verified = null;
                failure = Result.REJECTED;
            } catch (ProfileRejected rejected) {
                verified = null;
                failure = Result.SESSION_REJECTED;
            } catch (SocketTimeoutException timeout) {
                verified = null;
                failure = Result.TIMEOUT;
            } catch (Exception unavailable) {
                verified = null;
                failure = Result.UNAVAILABLE;
            }
            Verified response = verified;
            Result outcome = failure;
            owner.post(() -> finish(original, response, outcome, callback));
        });
    }

    private void finish(UUID original, Verified response, Result outcome, Consumer<Result> callback) {
        if (closed || !repository.currentSnapshot().getSessionEpoch().equals(original)) return;
        pending = false;
        if (response == null) {
            callback.accept(outcome);
            return;
        }
        long remaining = response.expiry.toEpochMilli() - System.currentTimeMillis();
        if (remaining <= 0) {
            callback.accept(Result.UNAVAILABLE);
            return;
        }
        active = response;
        repository.acceptVerified(original, response.userId);
        UUID scope = repository.currentSnapshot().getSessionEpoch();
        owner.postDelayed(() -> {
            if (!closed && scope.equals(repository.currentSnapshot().getSessionEpoch())) logout();
        }, remaining);
        callback.accept(Result.SUCCESS);
    }

    public void checkExpiry() {
        if (active != null && !Instant.now().isBefore(active.expiry)) logout();
    }

    public void logout() {
        Verified previous = active;
        active = null;
        pending = false;
        repository.logout(repository.currentSnapshot().getSessionEpoch());
        if (previous != null && !closed) {
            network.execute(() -> revoke(previous.refresh));
        }
    }

    @Override public void close() {
        if (closed) return;
        logout();
        closed = true;
        owner.removeCallbacksAndMessages(null);
        network.shutdown();
    }

    private void revoke(String refresh) {
        try {
            request("/api/v1/auth/logout", new JSONObject().put("refreshToken", refresh), null);
        } catch (Exception unavailable) {
            // Local scope was already retired. Do not replay the request.
        }
    }

    private Verified loginOnServer(String phone, String password) throws Exception {
        String envelope = request("/api/v1/auth/login",
                new JSONObject().put("phoneE164", phone).put("password", password), null);
        JSONObject login = new JSONObject(envelope);
        UUID account = uuid(login.getJSONObject("user").getString("id"));
        String refresh = login.getString("refreshToken");
        Instant expiry = Instant.parse(login.getString("accessExpiresAt"));
        String bearer = login.getString("accessToken");
        try {
            if (bearer.trim().isEmpty() || refresh.trim().isEmpty()) throw new IOException("Missing credential");
            SelfProfile profile = SelfProfile.parse(request("/api/v1/users/me", null, bearer), account);
            // The server verified this exact bearer on /users/me. Read its claims only to
            // correlate the verified bearer with the login envelope, never as local authority.
            String[] parts = bearer.split("[.]", -1);
            if (parts.length != 3) throw new IOException("Invalid access token");
            String payload = new String(
                    android.util.Base64.decode(parts[1], android.util.Base64.URL_SAFE),
                    StandardCharsets.UTF_8);
            UUID session = correlatedSessionId(envelope, payload);
            JSONObject claims = new JSONObject(payload);
            if (!account.equals(uuid(claims.getString("sub")))
                    || !expiry.equals(Instant.ofEpochSecond(claims.getLong("exp")))
                    || !Instant.now().isBefore(expiry)) {
                throw new IOException("Auth identity mismatch or expiry");
            }
            return new Verified(account, session, refresh, bearer, expiry, profile);
        } catch (Rejected denied) {
            revoke(refresh);
            throw new ProfileRejected();
        } catch (Exception failure) {
            revoke(refresh);
            throw failure;
        }
    }

    private String request(String path, JSONObject body, String bearer) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) base.resolve(path).toURL().openConnection();
        try {
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(5000);
            connection.setUseCaches(false);
            connection.setRequestProperty("Accept", "application/json");
            if (bearer != null) connection.setRequestProperty("Authorization", "Bearer " + bearer);
            if (body != null) {
                byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
                connection.setRequestMethod("POST");
                connection.setRequestProperty("Content-Type", "application/json");
                connection.setDoOutput(true);
                connection.setFixedLengthStreamingMode(payload.length);
                try (var stream = connection.getOutputStream()) { stream.write(payload); }
                finally { java.util.Arrays.fill(payload, (byte) 0); }
            }
            int status = connection.getResponseCode();
            if (status == 401) throw new Rejected();
            if (status == 204 && bearer == null && body != null) return "";
            if (status != 200) throw new IOException("Auth service unavailable");
            try (InputStream stream = connection.getInputStream()) {
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                byte[] chunk = new byte[4096];
                int count;
                while ((count = stream.read(chunk)) != -1) {
                    if (bytes.size() + count > 65536) throw new IOException("Auth response too large");
                    bytes.write(chunk, 0, count);
                }
                return StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes.toByteArray())).toString();
            }
        } finally {
            connection.disconnect();
        }
    }

    // Only called after /users/me has verified the same bearer. No credential decoding for authority.
    static UUID correlatedSessionId(String envelope, String claims) throws IOException {
        UUID session = readSessionId(envelope, "sessionId");
        if (!session.equals(readSessionId(claims, "sid"))) throw new IOException("Session mismatch");
        return session;
    }

    private static UUID readSessionId(String json, String field) throws IOException {
        try (JsonReader in = new JsonReader(new StringReader(json))) {
            UUID result = null;
            in.beginObject();
            while (in.hasNext()) {
                if (!field.equals(in.nextName())) {
                    in.skipValue();
                    continue;
                }
                if (result != null || in.peek() != JsonToken.STRING) throw new IOException("Invalid session");
                result = uuid(in.nextString());
            }
            in.endObject();
            if (result == null || in.peek() != JsonToken.END_DOCUMENT) throw new IOException("Invalid session");
            return result;
        } catch (IllegalArgumentException | IllegalStateException invalid) {
            throw new IOException("Invalid session");
        }
    }

    private static UUID uuid(String text) throws IOException {
        UUID parsed = UUID.fromString(text);
        if (!parsed.toString().equals(text)) throw new IOException("Invalid account identifier");
        return parsed;
    }

    private static final class Rejected extends IOException {}
    private static final class ProfileRejected extends IOException {}

    private static final class Verified {
        final UUID userId;
        final String refresh;
        final String bearer;
        final Instant expiry;
        final SelfProfile profile;
        volatile boolean rejected;
        final UUID serverSessionId;

        Verified(UUID userId, UUID serverSessionId, String refresh, String bearer, Instant expiry,
                 SelfProfile profile) {
            this.serverSessionId = serverSessionId;
            this.userId = userId;
            this.refresh = refresh;
            this.bearer = bearer;
            this.expiry = expiry;
            this.profile = profile;
        }
    }
}
