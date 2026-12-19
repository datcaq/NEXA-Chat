package com.nexa.chat.feature.messaging.inbox;

import android.os.Handler;
import android.os.Looper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.Supplier;
import okhttp3.Call;
import okhttp3.HttpUrl;
import okhttp3.Request;
import okhttp3.Response;

/**
 * Owned foreground V3.1 inbox-only REST lifecycle. The Call.Factory MUST be supplied by
 * ForegroundAuthSession.scopedHttpClient; no token is accepted or cached here.
 * All UI callbacks are dispatched on main. No socket or unapproved feature endpoint is opened.
 */
public final class PremiumInboxRestController implements AutoCloseable {
    public enum Event { LOADING, READY, UNSUPPORTED, FAILED, INVALIDATED }
    private final Call.Factory client;
    private final HttpUrl origin;
    private final PremiumInboxState.Scope expected;
    private final Supplier<PremiumInboxState.Scope> active;
    private final PremiumInboxState state;
    private final Consumer<Event> callback;
    private final java.util.concurrent.Executor main;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private PremiumInboxWire.Capabilities capabilities;
    private volatile boolean closed;
    private volatile long generation;
    private volatile Call running;
    public PremiumInboxRestController(Call.Factory client, HttpUrl origin, PremiumInboxState.Scope scope,
            Supplier<PremiumInboxState.Scope> currentScope, Consumer<Event> callback) {
        this(client, origin, scope, currentScope, callback, new Handler(Looper.getMainLooper())::post);
    }

    PremiumInboxRestController(Call.Factory client, HttpUrl origin, PremiumInboxState.Scope scope,
            Supplier<PremiumInboxState.Scope> currentScope, Consumer<Event> callback,
            java.util.concurrent.Executor main) {
        this.main = main;
        this.client = Objects.requireNonNull(client);
        this.origin = Objects.requireNonNull(origin);
        if (!origin.isHttps() || !"/".equals(origin.encodedPath())
                || origin.query() != null || origin.fragment() != null
                || !origin.username().isEmpty() || !origin.password().isEmpty())
            throw new IllegalArgumentException("HTTPS origin required");
        this.expected = Objects.requireNonNull(scope);
        this.active = Objects.requireNonNull(currentScope);
        this.callback = Objects.requireNonNull(callback);
        this.state = new PremiumInboxState(scope);
    }
    public PremiumInboxWire.Capabilities discovery() { return live(generation) ? capabilities : null; }

    public boolean supportsUnread() { return capabilities != null && capabilities.cursor; }

    public ReadCursorClient reader(PremiumInboxState.Summary row) {
        if (capabilities == null || !capabilities.cursor
                || !live(generation) || !state.owns(expected, row)) return null;
        return new ReadCursorClient(client, origin, expected, active, row, capabilities, main);
    }

    public PremiumInboxState projection() { return state; }
    private boolean live(long id) { return !closed && id == generation && expected.equals(active.get()); }
    private void notifyMain(long id, Event event) {
        main.execute(() -> { if (live(id)) callback.accept(event); });
    }
    /** Invalidate synchronously on the caller/UI thread before any pending response can display. */
    public void invalidate() {
        if (closed) return;
        generation++;
        Call old = running;
        if (old != null) old.cancel();
        capabilities = null;
        state.invalidate();
        callback.accept(Event.INVALIDATED);
    }

    public void refresh() { refresh(PremiumInboxState.Filter.ALL); }

    public void refresh(PremiumInboxState.Filter filter) {
        refresh(filter, null);
    }

    /** null loads all partitions. A partition change always starts a new cursor chain. */
    public void refresh(PremiumInboxState.Filter filter, Boolean archived) {
        Objects.requireNonNull(filter);
        if (closed) return;
        long id = generation + 1;
        invalidate();
        if (!live(id)) return;
        notifyMain(id, Event.LOADING);
        worker.execute(() -> load(id, filter, archived, true));
    }
    private static final class UnsupportedEndpoint extends IOException {}

    private static final class InvalidatedPage extends IOException {}

    private String request(long id, HttpUrl url) throws IOException {
        if (!live(id)) throw new IOException("Scope retired");
        Call call = client.newCall(new Request.Builder().url(url).get()
                .header("Accept","application/json").header("Cache-Control","no-store").build());
        running = call;
        if (!live(id)) {
            call.cancel();
            running = null;
            throw new IOException("Scope retired");
        }
        try (Response response = call.execute()) {
            if (!live(id)) throw new IOException("Scope retired");
            // C2 also conceals authority denial as Inbox 404. Never downgrade that to legacy.
            if (response.code() == 405 || response.code() == 501
                    || (response.code() == 404 && url.encodedPath().equals("/api/v1/capabilities")))
                throw new UnsupportedEndpoint();
            if (response.code() == 409 && url.queryParameter("cursor") != null) {
                var error = com.google.gson.JsonParser.parseString(response.peekBody(4096).string());
                String code = error.getAsJsonObject().get("code").getAsString();
                if ("CURSOR_EXPIRED".equals(code) || "MEMBERSHIP_CHANGED".equals(code))
                    throw new InvalidatedPage();
            }
            if (response.code() != 200 || response.body() == null) throw new IOException("HTTP " + response.code());
            byte[] bytes = response.peekBody(262145).bytes();
            if (bytes.length > 262144) throw new IOException("Oversized response");
            return new String(bytes, StandardCharsets.UTF_8);
        } finally { if (running == call) running = null; }
    }
    private void load(long id, PremiumInboxState.Filter filter, Boolean archived, boolean canRestart) {
        try {
            String discovery = request(id, origin.newBuilder().encodedPath("/api/v1/capabilities").build());
            var discovered = PremiumInboxWire.capabilities(discovery);
            if (!discovered.inbox) {
                notifyMain(id, Event.UNSUPPORTED);
                return;
            }
            var requested = filter == PremiumInboxState.Filter.UNREAD && !discovered.cursor
                    ? PremiumInboxState.Filter.ALL : filter;
            List<PremiumInboxState.Summary> all = new ArrayList<>();
            Set<java.util.UUID> ids = new HashSet<>();
            Set<String> cursors = new HashSet<>();
            String cursor = null, revision = null;
            int pages = 0;
            do {
                if (!live(id) || ++pages > 100) throw new IOException("Pagination limit");
                HttpUrl.Builder url = origin.newBuilder().encodedPath("/api/v1/inbox")
                        .addQueryParameter("filter", requested.name()).addQueryParameter("limit","100");
                if (archived != null) {
                    if (!discovered.archive) throw new UnsupportedEndpoint();
                    url.addQueryParameter("archived", archived.toString());
                }
                if (cursor != null) url.addQueryParameter("cursor",cursor);
                PremiumInboxWire.Page page = PremiumInboxWire.page(request(id,url.build()));
                if (revision == null) revision = page.revision;
                else if (!revision.equals(page.revision)) throw new IOException("Snapshot changed");
                for (PremiumInboxState.Summary row : page.rows) {
                    if (!discovered.cursor && (row.unreadCount() != null || row.readThrough() != null))
                        throw new IOException("Undisclosed progress capability");
                    if (requested == PremiumInboxState.Filter.UNREAD
                            && (row.unreadCount() == null || row.unreadCount() == 0))
                        throw new IOException("Unexpected row in UNREAD");
                    if (requested == PremiumInboxState.Filter.GROUP && row.type() != PremiumInboxState.Type.GROUP)
                        throw new IOException("Unexpected DIRECT in GROUP");
                    if (!ids.add(row.conversationId())) throw new IOException("Duplicate across pages");
                    all.add(row);
                }
                cursor = page.nextCursor;
                if (cursor != null && !cursors.add(cursor)) throw new IOException("Cursor cycle");
            } while (cursor != null);
            if (!live(id)) return;
            final String completeRevision = revision;
            final List<PremiumInboxState.Summary> complete = java.util.Collections.unmodifiableList(all);
            main.execute(() -> {
                if (!live(id)) return;
                if (state.snapshot(expected, completeRevision, complete)) {
                    capabilities = discovered;
                    callback.accept(Event.READY);
                }
            });
        } catch (InvalidatedPage stale) {
            // Rediscover capability and rebuild from scratch. Never mix grants across pages.
            if (canRestart && live(id)) load(id, filter, archived, false);
            else notifyMain(id, Event.FAILED);
        } catch (UnsupportedEndpoint missing) {
            notifyMain(id, Event.UNSUPPORTED);
        } catch (IOException | RuntimeException failure) {
            notifyMain(id, Event.FAILED);
        }
    }
    /** Logout, grant retirement, account switch, Home teardown or socket reconnect. */
    @Override public void close() {
        if (closed) return;
        closed = true;
        generation++;
        Call call = running;
        if (call != null) call.cancel();
        worker.shutdownNow();
        capabilities = null;
        state.invalidate();
        callback.accept(Event.INVALIDATED);
    }
}
