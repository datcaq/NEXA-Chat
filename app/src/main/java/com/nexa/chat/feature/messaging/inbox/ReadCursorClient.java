package com.nexa.chat.feature.messaging.inbox;

import com.google.gson.JsonArray;
import com.nexa.chat.feature.messaging.advanced.MessageActions;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Scope;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Summary;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Type;
import java.io.IOException;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.function.Supplier;
import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/** One foreground admission. All mutation is serialized by the UI owner. No automatic initialization. */
public final class ReadCursorClient implements AutoCloseable {
    private final PremiumInboxWire.Capabilities capabilities;
    private final PremiumEvents events = new PremiumEvents(true);
    public enum Failure { INVALID, SESSION, DENIED, CHANGED, UNAVAILABLE }
    private java.util.function.Consumer<Failure> invalidate = ignored -> {};
    private Runnable committed = () -> {};
    private final Call.Factory http;
    private final HttpUrl origin;
    private final Scope expected;
    private final Supplier<Scope> current;
    private final Executor main;
    private final UUID conversation, lineage;
    private final boolean group;
    private final String visibility;
    private final TreeMap<Long, UUID> history = new TreeMap<>();
    private final TreeMap<Long, UUID> groupPrefix = new TreeMap<>();
    private final Set<UUID> ids = new HashSet<>(), observed = new HashSet<>();
    private long through;
    private Call pending;
    private boolean closed, loaded;

    ReadCursorClient(Call.Factory http, HttpUrl origin, Scope expected, Supplier<Scope> current,
            Summary row, PremiumInboxWire.Capabilities capabilities, Executor main) {
        this.capabilities = capabilities;
        this.http = http;
        this.origin = origin;
        this.expected = expected;
        this.current = current;
        this.main = main;
        conversation = row.conversationId();
        group = row.type() == Type.GROUP;
        lineage = group ? row.membershipPeriod() : row.directAuthorityId();
        visibility = row.visibilityRevision();
        closed = !capabilities.cursor || !origin.isHttps()
                || origin.query() != null || origin.fragment() != null;
        if (!closed) {
            try {
                // Null stays unknown in the projection. A first write still requires a full observed prefix.
                if (row.readThrough() != null) through = PremiumInboxWire.bigint(row.readThrough());
                PremiumInboxWire.bigint(visibility);
            } catch (IllegalArgumentException malformed) { close(); }
        }
    }

    private com.nexa.chat.feature.messaging.advanced.ChatTools tools;
    private volatile com.nexa.chat.feature.messaging.advanced.ChatAdmission admission;

    /** Worker-safe identity check. Only the UI owner creates or retires this admission. */
    public com.nexa.chat.feature.messaging.advanced.ChatAdmission currentAdmission() { return admission; }

    public com.nexa.chat.feature.messaging.advanced.ChatAdmission admission() {
        if (!active() || !capabilities.inbox || !capabilities.cursor) return null;
        if (admission == null) admission = new com.nexa.chat.feature.messaging.advanced.ChatAdmission(
                expected, group ? Type.GROUP : Type.DIRECT, conversation, lineage, PremiumInboxWire.bigint(visibility));
        return admission;
    }

    public void bindTools(com.nexa.chat.feature.messaging.advanced.ChatTools extension) {
        if (tools != null || !active() || admission == null || extension.actions().admission() != admission)
            extension.close();
        else tools = extension;
    }

    public com.nexa.chat.feature.messaging.advanced.ChatTools tools() { return tools; }
    public void refreshSummary() { if (active()) committed.run(); }

    private Runnable groupChanged = () -> {};
    public Runnable observeGroupCalls(Runnable callback) {
        groupChanged = callback;
        return () -> { if (groupChanged == callback) groupChanged = () -> {}; };
    }

    private Runnable summaryInvalidated = () -> {};
    private boolean registeredOnce;
    public void onSummaryInvalidated(Runnable callback) { summaryInvalidated = callback; }
    private Runnable badge = () -> {};

    public void onUnreadInvalidated(Runnable callback) { badge = callback; }
    private Runnable refreshRetired = () -> {};
    public void onMembershipRetired(Runnable refresh) { refreshRetired = refresh; }
    public Runnable retirementRefresh() { return refreshRetired; }
    public Runnable unreadInvalidation() { return badge; }

    public void onCommitted(Runnable callback) { committed = callback; }

    public boolean boundToGroup(UUID id, UUID period) {
        return group && conversation.equals(id) && lineage.equals(period);
    }

    public boolean matches(Summary row) {
        return active() && conversation.equals(row.conversationId())
                && visibility.equals(row.visibilityRevision())
                && (group ? row.type() == Type.GROUP && lineage.equals(row.membershipPeriod())
                          : row.type() == Type.DIRECT && lineage.equals(row.directAuthorityId()));
    }

    public void onInvalidated(java.util.function.Consumer<Failure> callback) { invalidate = callback; }

    private ServingReactions serving;
    private Runnable typedCommit = () -> {};
    public void onTypedCommit(Runnable refresh) { if (active()) typedCommit = refresh; }
    private volatile boolean echoed;
    private com.nexa.chat.feature.messaging.advanced.ServingMessages messages;
    private final java.util.concurrent.ExecutorService typedWorker =
            java.util.concurrent.Executors.newSingleThreadExecutor();

    private PremiumPanel premiumPanel;
    private TypedRows mediaRows;

    public TypedRows mediaRows(androidx.appcompat.app.AppCompatActivity host,
                               com.nexa.chat.ui.ConversationScreen screen) {
        if (!active() || !echoed || messages == null || tools != null) return null;
        var bound=messages;
        if(mediaRows!=null && !mediaRows.mountedOn(screen)){
            mediaRows.close();
            mediaRows=null;
        }
        if (mediaRows==null) mediaRows=new TypedRows(host,screen,bound,typedWorker,
                () -> echoed && active() && bound==messages,premiumPanel,group);
        return mediaRows;
    }

    public void mountPremium(android.widget.LinearLayout parent, com.nexa.chat.ui.ComposerActions controls,
                             java.util.function.BooleanSupplier authorized) {
        if (messages == null) return;
        premiumPanel = new PremiumPanel(parent, controls, capabilities, messages, typedWorker,
                () -> echoed && active() && authorized.getAsBoolean(),group,() -> typedCommit.run());
    }

    // The classic GROUP page omits replyToMessageId. Coalesce one authorized
    // typed history lookup per rendering and apply only to the original rows.
    private final class GroupQuotes implements MessageActions.Replies {
        private final Map<UUID,MessageActions.Row> queued = new java.util.LinkedHashMap<>();
        private boolean fetching;

        @Override public boolean submit(MessageActions.Pending operation) { return reply(operation); }
        @Override public boolean requiresLookup() { return true; }
        @Override public void published(MessageActions.Row row) {
            queued.put(row.messageId,row);
            if (!fetching && queued.size()==1) main.execute(this::lookup);
        }
        private void lookup() {
            if (!echoed || fetching || queued.isEmpty() || !active() || messages==null) return;
            var session=messages;
            var batch=new java.util.LinkedHashMap<>(queued);
            queued.clear();
            fetching=true;
            typedWorker.execute(()->{
                Map<UUID,UUID> quotes=new java.util.HashMap<>();
                try {
                    for (var item:session.history()) {
                        var row=item.getAsJsonObject();
                        var target=row.get("replyToMessageId");
                        if (target==null || target.isJsonNull()) continue;
                        var id=UUID.fromString(row.get("messageId").getAsString());
                        if (batch.containsKey(id)) quotes.put(id,UUID.fromString(target.getAsString()));
                    }
                } catch (Exception unavailable) { quotes.clear(); }
                main.execute(()->{
                    fetching=false;
                    if (!active() || !echoed || session!=messages || serving==null) return;
                    var actions=serving.actions;
                    quotes.forEach((id,target)->{
                        if (actions.contains(target)) actions.authorizeQuote(batch.get(id),target);
                    });
                    lookup();
                });
            });
        }
    }
    private final GroupQuotes groupQuotes = new GroupQuotes();

    private boolean reply(com.nexa.chat.feature.messaging.advanced.MessageActions.Pending op) {
        if (!active() || !echoed || messages == null || !capabilities.reply || !serving.actions.contains(op.replyToMessageId)) return false;
        var session = messages;
        typedWorker.execute(() -> {
            UUID result = null;
            try {
                session.history();
                var response = session.send(session.reply(op.clientMessageId,op.body,op.replyToMessageId));
                if (op.replyToMessageId.toString().equals(response.get("replyToMessageId").getAsString()))
                    result = UUID.fromString(response.get("messageId").getAsString());
            } catch (Exception unavailable) { /* no automatic replay */ }
            UUID confirmed = result;
            main.execute(() -> {
                if (active() && session == messages && serving != null) {
                    serving.actions.replyResult(op,confirmed,confirmed==null?null:op.replyToMessageId);
                    if (confirmed != null) typedCommit.run();
                }
            });
        });
        return true;
    }
    private boolean windowPausing, suspendedGroup;
    public boolean resumingGroupWindow() { return suspendedGroup && group && active(); }

    /** Suspend only a foreground GROUP window, never an authority or transport failure. */
    public void pauseWindow(Runnable suspend) {
        if (!group || tools != null || !active()) { suspend.run(); return; }
        windowPausing = true;
        suspendedGroup = true;
        echoed = false;
        typedCommit = () -> {};
        if (mediaRows != null) { mediaRows.close(); mediaRows = null; }
        if (serving != null) serving.disconnected();
        if (pending != null) { pending.cancel(); pending = null; }
        groupQuotes.queued.clear();
        loaded = false;
        history.clear();
        ids.clear();
        groupPrefix.clear();
        observed.clear();
        try { suspend.run(); } finally { windowPausing = false; }
    }

    public void releaseGroupTransport() {
        if (!windowPausing) close();
    }

    public boolean matchesGroup(UUID id, UUID period, String revision) {
        return group && active() && conversation.equals(id) && lineage.equals(period)
                && visibility.equals(revision);
    }

    public boolean premiumSocket() { return active() && tools == null && capabilities.inbox && capabilities.cursor && capabilities.premiumWss; }

    public com.nexa.chat.feature.messaging.advanced.MessageActions servingActions() {
        if (!premiumSocket() || admission() == null) return null;
        if (messages == null && capabilities.timeline && !com.nexa.chat.BuildConfig.AUTH_BASE_URL.isEmpty()
                && origin.equals(HttpUrl.get(com.nexa.chat.BuildConfig.AUTH_BASE_URL))) {
            var original = admission;
            messages = com.nexa.chat.feature.messaging.advanced.ServingMessages.foreground(http,origin,
                    original,capabilities,() -> echoed && original == admission && expected.equals(current.get()));
        }
        if (!capabilities.reaction) return null;
        if (serving == null) serving = new ServingReactions(http, origin, main, admission,
                () -> active() ? admission : null, () -> retireAndRefresh(Failure.DENIED), messages != null && capabilities.reply ? (group ? groupQuotes : this::reply) : null);
        return serving.actions;
    }

    public void resumeComposer() {
        if (premiumPanel != null && echoed && active()) premiumPanel.admissionChanged();
    }

    public void negotiatedServing() {
        echoed = premiumSocket();
        if (echoed) {
            suspendedGroup = false;
            if (group && active()) groupChanged.run();
            if (registeredOnce && active()) summaryInvalidated.run();
            registeredOnce = true;
        }
        if (serving != null && echoed) serving.connected();
        if (group && echoed) groupQuotes.lookup();
        resumeComposer();
    }

    public void reactionsFor(UUID id) {
        if (serving != null && active()) serving.visible(id);
    }

    public void event(String text, boolean negotiated) {
        if (!active() || !events.invalidates(text, negotiated, capabilities, conversation, group, lineage, visibility)) return;
        var frame = JsonParser.parseString(text).getAsJsonObject();
        if (!premiumSocket() || !visibility.equals(frame.get("visibilityRevision").getAsString())) {
            retireAndRefresh(Failure.CHANGED);
            return;
        }
        String kind = frame.get("kind").getAsString();
        if ("SUMMARY_CHANGED".equals(kind)) {
            if (serving != null) serving.refresh();
            if (group) groupChanged.run();
            summaryInvalidated.run();
        }
        // WSS invalidates cached evidence only. The authenticated sender history owns the state.
        if (!group && echoed && capabilities.receipt
                && ("DELIVERY_CONFIRMED".equals(kind) || "READ_ADVANCED".equals(kind))) typedCommit.run();
        badge.run();
    }

    private void retireAndRefresh(Failure failure) {
        var callback = invalidate;
        close();
        callback.accept(failure);
    }

    private final Map<UUID, Call> deliveries = new java.util.HashMap<>();
    private final Set<UUID> delivered = new HashSet<>();
    private final Map<UUID, DirectReceiptClient.State> receipts = new java.util.HashMap<>();

    public boolean scopedHistory(Request.Builder request, UUID room, UUID authority) {
        if (group || !(capabilities.receipt || (capabilities.timeline && premiumSocket())) || !conversation.equals(room)
                || !lineage.equals(authority) || !active()) return false;
        request.header("X-Direct-Authority", lineage.toString())
                .header("X-Visibility-Revision", visibility);
        return true;
    }

    public void received(UUID room, UUID authority, UUID id, UUID sender) {
        if (!capabilities.receipt || expected.account().equals(sender) || deliveries.containsKey(id)
                || delivered.contains(id) || deliveries.size() >= 32) return;
        var request = new Request.Builder().url(origin.newBuilder().encodedPath(
                "/api/v1/conversations/" + conversation + "/messages/" + id + "/delivery").build());
        if (!scopedHistory(request, room, authority)) return;
        try {
            Call call = http.newCall(request.put(RequestBody.create(new byte[0], null)).build());
            deliveries.put(id, call);
            call.enqueue(new Callback() {
                private void finish(boolean ok) {
                    main.execute(() -> {
                        if (deliveries.remove(id, call) && active() && ok) delivered.add(id);
                    });
                }
                @Override public void onFailure(Call c, IOException error) { finish(false); }
                @Override public void onResponse(Call c, Response response) {
                    try (Response result = response) { finish(result.code() == 204); }
                }
            });
        } catch (RuntimeException unavailable) { deliveries.remove(id); }
    }

    public void reconcile(UUID room, UUID authority, java.util.List<org.json.JSONObject> rows) {
        receipts.clear();
        if (!active() || !capabilities.receipt || group || !conversation.equals(room)
                || !lineage.equals(authority)) return;
        for (var row : rows) {
            try {
                if (!expected.account().toString().equals(row.getString("senderId"))) continue;
                UUID id = UUID.fromString(row.getString("messageId"));
                var evidence = row.optJSONObject("receipt");
                if (evidence == null || !id.toString().equals(evidence.getString("messageId"))) continue;
                boolean read = !evidence.isNull("readAt");
                if (!read && evidence.isNull("deliveredAt")) continue;
                java.time.Instant.parse(evidence.getString(read ? "readAt" : "deliveredAt"));
                receipts.put(id, read ? DirectReceiptClient.State.SEEN : DirectReceiptClient.State.DELIVERED);
            } catch (org.json.JSONException | RuntimeException invalid) {
                // Incomplete or unrelated evidence leaves this message unknown.
            }
        }
    }

    public DirectReceiptClient.State receipt(UUID id) {
        return active() ? receipts.get(id) : null;
    }

    public boolean active() {
        if (!closed && !expected.equals(current.get())) close();
        return !closed;
    }

    /** Supply the entire authorized HISTORY before any viewport observations. Never include LIVE. */
    public void history(UUID id, UUID authority, String groupVisibility, Map<Long, UUID> persisted) {
        if (!active()) return;
        if (!conversation.equals(id) || !lineage.equals(authority)
                || (group ? !visibility.equals(groupVisibility) : groupVisibility != null)) {
            close();
            return;
        }
        if (loaded) return;
        if (!group) directTip = persisted.isEmpty() ? through : java.util.Collections.max(persisted.keySet());
        append(persisted);
        loaded = active();
    }

    /** Only a completed GROUP history under the same admission can extend the read prefix. */
    public void refreshGroupHistory(UUID id, UUID authority, String groupVisibility, Map<Long, UUID> persisted) {
        if (!active() || !group || !loaded) return;
        if (!conversation.equals(id) || !lineage.equals(authority) || !visibility.equals(groupVisibility)) {
            close();
            return;
        }
        var ordered = new TreeMap<>(persisted);
        long high = groupPrefix.isEmpty() ? 0 : groupPrefix.lastKey();
        if (!ordered.headMap(high, true).equals(groupPrefix)) {
            close();
            return;
        }
        append(ordered.tailMap(high, false));
    }

    private void append(Map<Long, UUID> persisted) {
        for (var entry : persisted.entrySet()) {
            if (entry.getKey() <= 0 || entry.getValue() == null || !ids.add(entry.getValue())) {
                close();
                return;
            }
            if (group) groupPrefix.put(entry.getKey(), entry.getValue());
            if (entry.getKey() > through) history.put(entry.getKey(), entry.getValue());
        }
    }

    private long directTip;

    // Extend only an authenticated, gap-free prefix. Rendering still has to call visible().
    public void directMessage(UUID room, UUID authority, long sequence, UUID id) {
        if (group || !loaded || !active() || !conversation.equals(room) || !lineage.equals(authority)
                || sequence <= directTip || sequence - directTip != 1 || ids.contains(id)) return;
        append(java.util.Collections.singletonMap(sequence, id));
        directTip = sequence;
    }

    public void visible(UUID message) {
        if (active() && loaded && ids.contains(message) && observed.add(message)) advance();
    }

    private void advance() {
        if (!active() || pending != null) return;
        JsonArray prefix = new JsonArray();
        long target = 0;
        for (var entry : history.entrySet()) {
            if (!observed.contains(entry.getValue()) || prefix.size() == 256) break;
            prefix.add(entry.getValue().toString());
            target = entry.getKey();
        }
        if (target == 0) return;
        final long requested = target;
        var body = new JsonObject();
        body.addProperty("throughMessageId", history.get(target).toString());
        body.addProperty("visibilityRevision", visibility);
        body.add("observedMessageIds", prefix);
        var url = origin.newBuilder().encodedPath("/api/v1/" + (group ? "groups/" : "conversations/")
                + conversation + "/read-cursor").build();
        var request = new Request.Builder().url(url).header("Cache-Control", "no-store");
        if (group) body.addProperty("membershipPeriodId", lineage.toString());
        else request.header("X-Direct-Authority", lineage.toString());
        try {
            pending = http.newCall(request.put(RequestBody.create(body.toString(),
                    MediaType.get("application/json"))).build());
            pending.enqueue(new Callback() {
                @Override public void onFailure(Call call, IOException failure) {
                    main.execute(() -> finish(call, requested, 0, null));
                }
                @Override public void onResponse(Call call, Response response) {
                    int status = response.code();
                    String json = null;
                    try (response) {
                        if (response.code() == 200 && response.body() != null
                                && !response.body().source().request(4097)) json = response.body().string();
                    } catch (IOException | RuntimeException ignored) { /* ambiguous commit */ }
                    String result = json;
                    main.execute(() -> finish(call, requested, status, result));
                }
            });
        } catch (RuntimeException unavailable) { close(); }
    }

    private static String field(JsonObject body, String key) {
        var value = body.getAsJsonPrimitive(key);
        if (!value.isString()) throw new IllegalArgumentException();
        return value.getAsString();
    }

    private void finish(Call call, long requested, int status, String json) {
        if (call != pending || !active()) return;
        pending = null;
        try {
            if (json == null) {
                switch (status) {
                    case 400: retireAndRefresh(Failure.INVALID); break;
                    case 401: retireAndRefresh(Failure.SESSION); break;
                    case 404: retireAndRefresh(Failure.DENIED); break;
                    case 409: retireAndRefresh(Failure.CHANGED); break;
                    default: retireAndRefresh(Failure.UNAVAILABLE);
                }
                return;
            }
            var body = JsonParser.parseString(json).getAsJsonObject();
            long sequence = PremiumInboxWire.bigint(field(body, "serverSequence"));
            PremiumInboxWire.bigint(field(body, "revision"));
            if (body.size() != 4 || !visibility.equals(field(body, "visibilityRevision"))
                    || sequence < requested || !history.containsKey(sequence)
                    || !history.get(sequence).toString().equals(field(body, "throughMessageId"))) {
                retireAndRefresh(Failure.INVALID);
                return;
            }
            through = sequence;
            history.headMap(through, true).clear();
        } catch (RuntimeException invalid) {
            retireAndRefresh(Failure.INVALID);
            return;
        }
        committed.run();
        advance();
    }

    @Override public void close() {
        for (Call call : new java.util.ArrayList<>(deliveries.values())) call.cancel();
        deliveries.clear();
        delivered.clear();
        receipts.clear();
        closed = true;
        suspendedGroup = false;
        typedCommit = () -> {};
        groupQuotes.queued.clear();
        echoed = false;
        if (mediaRows != null) mediaRows.close();
        mediaRows = null;
        if (messages != null) messages.close();
        if (premiumPanel != null) { premiumPanel.close(); premiumPanel = null; }
        messages = null;
        typedWorker.shutdownNow();
        if (serving != null) serving.close();
        serving = null;
        admission = null;
        var bound = tools;
        tools = null;
        if (bound != null) bound.close();
        invalidate = ignored -> {};
        refreshRetired = () -> {};
        groupChanged = () -> {};
        summaryInvalidated = () -> {};
        badge = () -> {};
        committed = () -> {};
        if (pending != null) pending.cancel();
        pending = null;
        history.clear();
        groupPrefix.clear();
        ids.clear();
        observed.clear();
    }
}
