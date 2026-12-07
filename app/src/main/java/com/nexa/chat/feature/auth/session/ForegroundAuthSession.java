package com.nexa.chat.feature.auth.session;

import android.os.Handler;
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

    public static final class SelfProfile {
        public final String displayName;
        public final String bio;

        private SelfProfile(String displayName, String bio) {
            this.displayName = displayName;
            this.bio = bio;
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
            network.execute(() -> revoke(previous));
        }
    }

    @Override public void close() {
        if (closed) return;
        logout();
        closed = true;
        owner.removeCallbacksAndMessages(null);
        network.shutdown();
    }

    private void revoke(Verified verified) {
        try {
            request("/api/v1/auth/logout", new JSONObject().put("refreshToken", verified.refresh), null);
        } catch (Exception unavailable) {
            // Local scope was already retired. Do not replay the request.
        }
    }

    private Verified loginOnServer(String phone, String password) throws Exception {
        JSONObject login = request("/api/v1/auth/login",
                new JSONObject().put("phoneE164", phone).put("password", password), null);
        UUID account = uuid(login.getJSONObject("user").getString("id"));
        UUID session = uuid(login.getString("sessionId"));
        String refresh = login.getString("refreshToken");
        Instant expiry = Instant.parse(login.getString("accessExpiresAt"));
        String bearer = login.getString("accessToken");
        Verified candidate = new Verified(account, refresh, bearer, expiry);
        try {
            if (bearer.trim().isEmpty() || refresh.trim().isEmpty()) throw new IOException("Missing credential");
            JSONObject profile = request("/api/v1/users/me", null, bearer);
            // The server verified this exact bearer on /users/me. Read its claims only to
            // correlate the verified bearer with the login envelope, never as local authority.
            String[] parts = bearer.split("[.]", -1);
            if (parts.length != 3) throw new IOException("Invalid access token");
            JSONObject claims = new JSONObject(new String(
                    android.util.Base64.decode(parts[1], android.util.Base64.URL_SAFE),
                    StandardCharsets.UTF_8));
            if (!account.equals(uuid(profile.getString("id")))
                    || !account.equals(uuid(claims.getString("sub")))
                    || !session.equals(uuid(claims.getString("sid")))
                    || !expiry.equals(Instant.ofEpochSecond(claims.getLong("exp")))
                    || !Instant.now().isBefore(expiry)) {
                throw new IOException("Auth identity mismatch or expiry");
            }
            return new Verified(account, refresh, bearer, expiry,
                    new SelfProfile(profile.isNull("displayName") ? "" : profile.getString("displayName"),
                            profile.isNull("bio") ? "" : profile.getString("bio")));
        } catch (Rejected denied) {
            revoke(candidate);
            throw new ProfileRejected();
        } catch (Exception failure) {
            revoke(candidate);
            throw failure;
        }
    }

    private JSONObject request(String path, JSONObject body, String bearer) throws Exception {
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
            if (status == 204) return new JSONObject();
            if (status != 200) throw new IOException("Auth service unavailable");
            try (InputStream stream = connection.getInputStream()) {
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                byte[] chunk = new byte[4096];
                int count;
                while ((count = stream.read(chunk)) != -1) {
                    if (bytes.size() + count > 65536) throw new IOException("Auth response too large");
                    bytes.write(chunk, 0, count);
                }
                return new JSONObject(bytes.toString(StandardCharsets.UTF_8.name()));
            }
        } finally {
            connection.disconnect();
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
        Verified(UUID userId, String refresh, String bearer, Instant expiry) {
            this(userId, refresh, bearer, expiry, null);
        }
        Verified(UUID userId, String refresh, String bearer, Instant expiry, SelfProfile profile) {
            this.userId = userId;
            this.refresh = refresh;
            this.bearer = bearer;
            this.expiry = expiry;
            this.profile = profile;
        }
    }
}
