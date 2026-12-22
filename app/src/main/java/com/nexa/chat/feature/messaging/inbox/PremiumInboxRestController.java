package com.nexa.chat.feature.messaging.inbox;

import com.nexa.chat.feature.messaging.v4.MessagingContract;
import com.nexa.chat.feature.messaging.v4.MessagingContractAdapter;
import com.nexa.chat.feature.messaging.v4.WorkSyncAdapter;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Scope;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Summary;
import android.os.Handler;
import java.util.Collections;
import java.util.Map;
import java.util.HashMap;
import java.util.UUID;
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
import okhttp3.Response;

/**
 * Foreground Inbox and preference REST lifecycle. The Call.Factory MUST be supplied by
 * ForegroundAuthSession.scopedHttpClient; no token is accepted or cached here.
 * All UI callbacks are dispatched on main. No socket or unapproved feature endpoint is opened.
 */
public final class PremiumInboxRestController implements AutoCloseable,
        MessagingContractAdapter.Source, WorkSyncAdapter.Source {
    private static final String ARCHIVE = "/api/v1/users/me/archive";
    private static final String WORK = "/api/v1/users/me/work-classification";
    // Mutable only on the owner thread. A new Inbox invalidates all preference projections.
    private long archiveRevision = -1, workRevision = -1;
    private Map<UUID, UUID> archived = Collections.emptyMap();
    private Set<UUID> classified = Collections.emptySet();
    private boolean saving;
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

    // The Global host supplies the session-bound TV2 PreferenceSource. Embedded projection
    // remains available to clients of the original standalone controller, never both at once.
    private boolean externalPreferences;
    public void useExternalPreferences() {
        if (generation != 0) throw new IllegalStateException("Bind before initial refresh");
        externalPreferences = true;
    }

    public boolean supportsUnread() { return capabilities != null && capabilities.cursor; }

    public boolean supportsArchive() {
        return !externalPreferences && capabilities != null && capabilities.archive && live(generation) && state.valid();
    }

    @Override public boolean enabled(Scope owner) {
        return !externalPreferences && capabilities != null && capabilities.work && expected.equals(owner)
                && live(generation) && state.valid();
    }

    @Override public Runnable subscribe(Scope owner, MessagingContractAdapter.Receiver receive) {
        if (expected.equals(owner) && supportsArchive())
            receive.snapshot(expected, archiveRevision, Collections.emptyList(), archived);
        else receive.failed();
        return () -> {};
    }

    @Override public Runnable subscribe(Scope owner, String revision, Consumer<WorkSyncAdapter.Snapshot> receive) {
        if (enabled(owner) && revision.equals(state.snapshotRevision()))
            receive.accept(new WorkSyncAdapter.Snapshot(expected, revision, workRevision, classified));
        return () -> {};
    }

    @Override public boolean submit(MessagingContract.Command command) {
        if (!supportsArchive() || command == null || !expected.equals(command.scope)
                || command.expectedRevision == null || command.expectedRevision != archiveRevision
                || command.action != MessagingContract.Action.ARCHIVE
                    && command.action != MessagingContract.Action.UNARCHIVE) return false;
        return update(ARCHIVE, command.target, command.authorityId, command.operation, command.expectedRevision,
                command.action == MessagingContract.Action.ARCHIVE);
    }

    @Override public boolean submit(Scope owner, WorkSyncAdapter.Change change) {
        return enabled(owner) && change != null && change.expectedRevision == workRevision
                && update(WORK, change.conversationId, change.authorityId, change.operationId,
                        change.expectedRevision, change.work);
    }

    private boolean update(String path, UUID conversation, UUID authority, UUID operation,
                           long revision, boolean selected) {
        if (saving || authority == null || operation == null) return false;
        Summary match = null;
        for (Summary row : state.rows(PremiumInboxState.Filter.ALL)) {
            if (row.conversationId().equals(conversation) && authority.equals(lineage(row))) match = row;
        }
        if (match == null || !state.owns(expected, match)) return false;
        final Summary original = match;
        long id = generation;
        saving = true;
        worker.execute(() -> {
            if (!live(id) || !state.owns(expected, original)) return;
            String flag = ARCHIVE.equals(path) ? "archived" : "work";
            var body = new com.google.gson.JsonObject();
            body.addProperty("operationId", operation.toString());
            body.addProperty("authorityId", authority.toString());
            body.addProperty("expectedRevision", revision);
            body.addProperty(flag, selected);
            var url = origin.newBuilder().encodedPath(path).addPathSegment(conversation.toString()).build();
            var request = new okhttp3.Request.Builder().url(url).header("Accept", "application/json")
                    .header("Cache-Control", "no-store").put(okhttp3.RequestBody.create(body.toString(),
                            okhttp3.MediaType.get("application/json"))).build();
            try {
                String response = exchange(id, request);
                long confirmed = PremiumInboxWire.confirmation(response, conversation, flag, selected);
                if (confirmed < revision) throw new IOException("Regressed preference revision");
                reconcile(id, path, confirmed);
            } catch (InvalidatedPage stale) {
                // 409 conflict or concealed 404. Drop the operation and refetch all authorities.
                reconcile(id, path, revision);
            } catch (IOException | RuntimeException failure) {
                main.execute(() -> {
                    if (!live(id)) return;
                    invalidate();
                    if (!closed && expected.equals(active.get())) callback.accept(Event.FAILED);
                });
            }
        });
        return true;
    }

    private void reconcile(long id, String path, long floor) {
        main.execute(() -> {
            if (!live(id)) return;
            if (ARCHIVE.equals(path)) archiveRevision = floor;
            else workRevision = floor;
            refresh();
        });
    }

    private static UUID lineage(Summary row) {
        return row.directAuthorityId() == null ? row.membershipPeriod() : row.directAuthorityId();
    }

    private void clearPreferences() {
        saving = false;
        archived = Collections.emptyMap();
        classified = Collections.emptySet();
    }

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
        clearPreferences();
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

    private boolean peerImages() {
        return com.nexa.chat.BuildConfig.DEBUG
                && "com.nexa.chat.combined2585".equals(com.nexa.chat.BuildConfig.APPLICATION_ID)
                && origin.isHttps() && "127.0.0.1".equals(origin.host())
                && (origin.port() == 36444 || origin.port() == 36445);
    }

    public void avatar(Summary row, Consumer<android.graphics.Bitmap> display) {
        final long id = generation;
        String ref = row.avatarRef();
        if (!peerImages() || !live(id) || ref == null || !ref.matches("[A-Za-z0-9_-]{64}")
                || row.directAuthorityId() == null || !state.rows(PremiumInboxState.Filter.ALL).contains(row)) return;
        worker.execute(() -> {
            if (!live(id)) return;
            HttpUrl url = origin.newBuilder().encodedPath("/api/v1/contacts/avatars/" + ref).build();
            var call = client.newCall(new okhttp3.Request.Builder().url(url)
                    .header("X-Nexa-Peer-Avatar","1").header("Cache-Control","no-store").build());
            running = call;
            try {
                if (!live(id)) return;
                try (var response = call.execute()) {
                    var body = response.body();
                    if (!live(id) || response.code() != 200 || !response.request().url().equals(url)
                            || !response.cacheControl().noStore() || body == null || body.contentType() == null
                            || body.contentLength() > 2097152) return;
                    String mime = body.contentType().toString();
                    if (!"image/jpeg".equals(mime) && !"image/png".equals(mime)) return;
                    if (body.source().request(2097153L)) return;
                    byte[] bytes = body.bytes();
                    var options = new android.graphics.BitmapFactory.Options();
                    options.inJustDecodeBounds = true;
                    android.graphics.BitmapFactory.decodeByteArray(bytes,0,bytes.length,options);
                    if (!mime.equals(options.outMimeType) || options.outWidth < 1 || options.outHeight < 1
                            || options.outWidth > 8192 || options.outHeight > 8192) return;
                    while (Math.max(options.outWidth,options.outHeight) / Math.max(1,options.inSampleSize) > 256)
                        options.inSampleSize = Math.max(1,options.inSampleSize) * 2;
                    options.inJustDecodeBounds = false;
                    var bitmap = android.graphics.BitmapFactory.decodeByteArray(bytes,0,bytes.length,options);
                    if (bitmap != null) main.execute(() -> {
                        if (live(id) && state.rows(PremiumInboxState.Filter.ALL).contains(row)) display.accept(bitmap);
                    });
                }
            } catch (IOException | RuntimeException denied) {
                // The newly bound row keeps its local fallback.
            } finally { running = null; }
        });
    }

    private String request(long id, HttpUrl url) throws IOException {
        return exchange(id, new okhttp3.Request.Builder().url(url).get()
                .header("Accept","application/json").header("Cache-Control","no-store").build());
    }

    private String exchange(long id, okhttp3.Request request) throws IOException {
        HttpUrl url = request.url();
        if (!live(id)) throw new IOException("Scope retired");
        Call call = client.newCall(request);
        running = call;
        if (!live(id)) {
            call.cancel();
            running = null;
            throw new IOException("Scope retired");
        }
        try (Response response = call.execute()) {
            if (!live(id)) throw new IOException("Scope retired");
            // C2 also conceals authority denial as Inbox 404. Never downgrade that to legacy.
            boolean preference = url.encodedPath().startsWith("/api/v1/users/me/");
            if (!preference && (response.code() == 405 || response.code() == 501
                    || (response.code() == 404 && url.encodedPath().equals("/api/v1/capabilities"))))
                throw new UnsupportedEndpoint();
            if (preference && request.method().equals("PUT")) {
                if (response.code() == 404) throw new InvalidatedPage();
                if (response.code() == 409) {
                    String code = com.google.gson.JsonParser.parseString(response.peekBody(4096).string())
                            .getAsJsonObject().get("code").getAsString();
                    if ("REVISION_CONFLICT".equals(code) || "IDEMPOTENCY_CONFLICT".equals(code))
                        throw new InvalidatedPage();
                }
            }
            if (response.code() == 409 && url.queryParameter("cursor") != null) {
                var error = com.google.gson.JsonParser.parseString(response.peekBody(4096).string());
                String code = error.getAsJsonObject().get("code").getAsString();
                if ("CURSOR_EXPIRED".equals(code) || "MEMBERSHIP_CHANGED".equals(code))
                    throw new InvalidatedPage();
            }
            if (response.code() != 200 || response.body() == null) throw new IOException("HTTP " + response.code());
            int limit = preference ? 524288 : 262144;
            byte[] bytes = response.peekBody(limit + 1L).bytes();
            if (bytes.length > limit) throw new IOException("Oversized response");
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
            // Preferences join the complete unpartitioned Inbox before any local filter or badge.
            var requested = !externalPreferences && (discovered.archive || discovered.work)
                    || filter == PremiumInboxState.Filter.UNREAD && !discovered.cursor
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
                boolean avatars = peerImages();
                String payload = avatars ? exchange(id, new okhttp3.Request.Builder().url(url.build())
                        .header("Accept","application/json").header("Cache-Control","no-store")
                        .header("X-Nexa-Peer-Avatar","1").build()) : request(id,url.build());
                PremiumInboxWire.Page page = PremiumInboxWire.page(payload, avatars);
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
            Set<UUID> saved = new HashSet<>(), work = new HashSet<>();
            long nextArchive = !externalPreferences && archived == null && discovered.archive ? PremiumInboxWire.preferences(request(id,
                    origin.newBuilder().encodedPath(ARCHIVE).build()), ids, saved) : -1;
            long nextWork = !externalPreferences && archived == null && discovered.work ? PremiumInboxWire.preferences(request(id,
                    origin.newBuilder().encodedPath(WORK).build()), ids, work) : -1;
            Map<UUID, UUID> grants = new HashMap<>();
            for (Summary row : all) {
                if (saved.contains(row.conversationId())) grants.put(row.conversationId(), lineage(row));
            }
            final String completeRevision = revision;
            final List<PremiumInboxState.Summary> complete = java.util.Collections.unmodifiableList(all);
            main.execute(() -> {
                if (!live(id)) return;
                if (nextArchive >= 0 && nextArchive < archiveRevision
                        || nextWork >= 0 && nextWork < workRevision) {
                    callback.accept(Event.FAILED);
                    return;
                }
                if (state.snapshot(expected, completeRevision, complete)) {
                    if (nextArchive >= 0) archiveRevision = nextArchive;
                    if (nextWork >= 0) workRevision = nextWork;
                    this.archived = Collections.unmodifiableMap(grants);
                    classified = Collections.unmodifiableSet(work);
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
        clearPreferences();
        state.invalidate();
        callback.accept(Event.INVALIDATED);
    }
}
