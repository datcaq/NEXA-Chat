package com.nexa.chat.feature.messaging.realtime;

import com.nexa.chat.feature.messaging.media.AttachmentMetadata;
import com.nexa.chat.feature.messaging.media.MediaTransferClient;
import android.os.Handler;
import android.os.Looper;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;
import com.nexa.chat.feature.auth.session.ForegroundAuthSession;
import com.nexa.chat.feature.auth.session.SessionRepository;
import com.nexa.chat.feature.auth.session.SessionSnapshot;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;
import java.util.UUID;
import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Response;
import org.json.JSONException;
import org.json.JSONObject;

/** Foreground DIRECT chat state. Auth owns the credential and publishes epoch invalidation. */
public final class DirectChatViewModel extends ViewModel implements AutoCloseable {
    private final Handler owner = new Handler(Looper.getMainLooper());
    private final ForegroundAuthSession auth;
    private final com.nexa.chat.feature.calling.CallController calls;
    private final com.nexa.chat.feature.calling.ConversationCalls roomCalls;
    private final UUID user;
    private final UUID epoch;
    private final UUID peer;
    private final DirectChatScope chat;
    private final HttpUrl base;
    private final OkHttpClient template = new OkHttpClient.Builder()
            .connectionPool(new okhttp3.ConnectionPool(5, 10, java.util.concurrent.TimeUnit.SECONDS))
            .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
            .build();
    private final SessionRepository.Subscription scope;
    private final MutableLiveData<Snapshot> changes = new MutableLiveData<>();
    private final TreeMap<Long, Row> rows = new TreeMap<>();
    private final Runnable reconnect = this::connect;
    private Call opening;
    private DirectRealtimeClient transport;
    private com.nexa.chat.ui.ConversationScreen photoScreen;
    private com.nexa.chat.feature.messaging.v4.PrivateProjection photo;
    private UUID photoConversation, photoGrant;
    private long photoVersion;
    private boolean visiblePhoto;

    void photoScreen(com.nexa.chat.ui.ConversationScreen screen) {
        clearPhoto();
        photoScreen=screen;
        visiblePhoto=screen!=null;
        refreshPhoto();
    }
    private void clearPhoto() {
        photoVersion++;
        if(photo!=null) photo.close();
        photo=null;
        if(photoScreen!=null) photoScreen.peerImage(null);
    }
    private void refreshPhoto() {
        clearPhoto();
        if(!com.nexa.chat.BuildConfig.STAGE_PEER_AVATAR || !visiblePhoto || photoScreen==null
                || !presentationReady() || photoConversation==null) return;
        long version=photoVersion;
        var binding=admission;
        var screen=photoScreen;
        var sid=auth.serverSessionId(user,epoch);
        if(!sid.isPresent())return;
        var scope=new com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Scope(user,epoch,sid.get());
        var source=new com.nexa.chat.feature.messaging.v4.ProjectionHost(auth,scope,template,base,
                ()->version==photoVersion && photoScreen==screen && screen.isShowing()
                        && binding==admission && binding.accepts() && presentationReady());
        var repo=new com.nexa.chat.feature.messaging.repository.ScopedDirectConversationRepository(
                auth.scopedHttpClient(template,user,epoch),base,
                ()->auth.serverSessionId(user,epoch).filter(sid.get()::equals).isPresent());
        repo.listConversations().whenComplete((rows,error)->owner.post(()->{
            if(error!=null || !source.live())return;
            for(var row:rows) {
                if(!photoConversation.toString().equals(row.getId()) || !peer.toString().equals(row.getPeerUserId())
                        || !photoGrant.equals(row.getDirectAuthorityId()))continue;
                screen.peerTitle(row.getTitle());
                String ref=row.getAvatarRef();
                if(ref!=null) photo=source.image(ref,()->version==photoVersion && ref.equals(row.getAvatarRef()),
                        ()->screen.peerImage(null),screen::peerImage);
                break;
            }
        }));
    }
    private DirectChatScope.Admission admission;
    private final DirectChatPresentationState presentation;
    private final PendingDirectSend pending;
    private DirectRealtimeClient.State state = DirectRealtimeClient.State.CONNECTING;
    private boolean closed;
    private int attempts;

    public static final class Row {
        public final UUID id, replyToMessageId, clientMessageId;
        final UUID sender;
        final long sequence;
        public final boolean own;
        public final String text;
        public final List<AttachmentMetadata> attachments;
        public final java.time.Instant displayedAt;
        Row(UUID id, boolean own, String text, List<AttachmentMetadata> attachments) {
            this(id, own, text, attachments, null, null, null, null, 0);
        }
        private Row(UUID id, boolean own, String text, List<AttachmentMetadata> attachments,
                    java.time.Instant displayedAt, UUID replyToMessageId, UUID clientMessageId, UUID sender, long sequence) {
            this.sender=sender;
            this.sequence=sequence;
            this.clientMessageId = own ? clientMessageId : null;
            this.replyToMessageId = replyToMessageId;
            this.displayedAt = displayedAt;
            this.attachments = attachments;
            this.id = id;
            this.own = own;
            this.text = text;
        }
    }

    public static final class Snapshot {
        public final List<Row> messages;
        public final DirectRealtimeClient.State state;
        public final DirectRealtimeClient.Settlement settlement;
        public final String pending;
        Snapshot(List<Row> messages, DirectRealtimeClient.State state,
                DirectRealtimeClient.Settlement settlement, String pending) {
            this.messages = messages;
            this.state = state;
            this.settlement = settlement;
            this.pending = pending;
        }
    }

    public DirectChatViewModel(ForegroundAuthSession auth, String origin, UUID user, UUID epoch, UUID peer) {
        this(auth, origin, user, epoch, peer, null);
    }

    public DirectChatViewModel(ForegroundAuthSession auth, String origin, UUID user, UUID epoch,
            UUID peer, UUID expectedConversation) {
        this(auth, origin, user, epoch, peer, expectedConversation, null);
    }

    private final UUID expectedGrant;
    private final UUID expectedConversation;

    boolean authorizes(com.nexa.chat.feature.messaging.advanced.MessageActions actions) {
        var scope = actions.admission();
        return current() && scope.type == com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Type.DIRECT
                && actions.belongsTo(expectedConversation, expectedGrant)
                && scope.session.account().equals(user) && scope.session.epoch().equals(epoch)
                && auth.serverSessionId(user, epoch).filter(scope.session.sessionId()::equals).isPresent();
    }
    private com.nexa.chat.feature.messaging.inbox.ReadCursorClient reader;

    com.nexa.chat.feature.messaging.advanced.ChatTools tools() {
        return reader == null ? null : reader.tools();
    }

    private Runnable refreshBadge = () -> {};

    com.nexa.chat.feature.messaging.advanced.MessageActions servingActions() {
        return reader == null || expectedGrant == null || expectedConversation == null ? null : reader.servingActions();
    }

    public void bindReader(com.nexa.chat.feature.messaging.inbox.ReadCursorClient reader) {
        this.reader = reader;
        refreshBadge = reader==null ? () -> {} : reader.unreadInvalidation();
    }

    void mountPremium(android.widget.LinearLayout parent, com.nexa.chat.ui.ComposerActions controls, android.widget.Button send) {
        if (reader != null && current()) reader.mountPremium(parent, controls, () -> presentationReady() && send.isEnabled());
    }

    boolean presentationReady() {
        return state == DirectRealtimeClient.State.READY && admission != null
                && admission.accepts() && current();
    }

    com.nexa.chat.feature.messaging.inbox.ReadCursorClient reader() {
        return presentationReady() ? reader : null;
    }

    private void retireReader() {
        if (reader != null) reader.close();
        reader = null;
    }

    public DirectChatViewModel(ForegroundAuthSession auth, String origin, UUID user, UUID epoch,
            UUID peer, UUID expectedConversation, UUID expectedGrant) {
        this.expectedGrant = expectedGrant;
        this.expectedConversation = expectedConversation;
        this.auth = auth;
        chat = new DirectChatScope(user, epoch, expectedConversation, () -> auth.isCurrentScope(user, epoch));
        presentation = chat.presentation;
        pending = chat.pending;
        this.user = user;
        this.epoch = epoch;
        this.peer = peer;
        roomCalls = com.nexa.chat.feature.calling.CallProvider.create(peer);
        calls = new com.nexa.chat.feature.calling.CallController(this::current,
                proposed -> presentationReady() && admission.permitsCall(proposed.chat)
                        && proposed.participants.contains(peer)
                        && auth.serverSessionId(user, epoch).filter(proposed.chat.session.sessionId()::equals).isPresent(),
                roomCalls, auth);
        base = HttpUrl.get(origin);
        if (!base.isHttps() || base.query() != null || base.fragment() != null
                || !base.username().isEmpty() || !base.password().isEmpty()) {
            throw new IllegalArgumentException("Trusted HTTPS origin required");
        }
        scope = auth.sessions().observe(owner::post, ignored -> {
            if (!current()) close();
        });
    }

    com.nexa.chat.ui.CallPanel.Port callPanel(androidx.appcompat.app.AppCompatActivity host, String title) {
        if (roomCalls != null) roomCalls.attach(host.getApplicationContext(), calls);
        return calls.bind(host, title);
    }

    void refreshPresentation() { if (current()) publish(); }

    public LiveData<Snapshot> changes() { return changes; }

    /** Verify the same Auth owner, canonical user and epoch before host reattachment. */
    public boolean canReattach(ForegroundAuthSession owner, SessionSnapshot admitted) {
        return auth == owner && admitted != null && admitted.isAuthenticatedIn(epoch)
                && user.equals(admitted.getCurrentUserId()) && current();
    }

    /** Detach all Activity-owned references while keeping the valid chat transport in memory. */
    public void detachForRecreation() { presentation.detach(); }

    boolean attachPresentation(Runnable detach) { return presentation.attach(detach); }
    void releasePresentation(Runnable detach) { presentation.release(detach); }
    boolean acceptsPresentation(Runnable detach) { return presentation.accepts(detach); }

    String draft() { return presentation.draft(); }
    void editDraft(String value) { presentation.edit(value); }

    void sendDraft() {
        if (send(presentation.draft())) presentation.edit("");
    }

    void startIfNeeded() { presentation.startOnce(this::connect); }

    public void connect() {
        owner.removeCallbacks(reconnect);
        if (!current() || opening != null) return;
        chat.disconnect();
        transport = null;
        admission = null;
        rows.clear();
        state = DirectRealtimeClient.State.CONNECTING;
        var request = DirectAdmissionHttp.open(base, peer);
        var scoped = auth.scopedHttpClient(template, user, epoch);
        opening = scoped.newCall(request);
        var requestCall = opening;
        publish();
        if (!current() || opening != requestCall) return;
        requestCall.enqueue(new Callback() {
            @Override public void onFailure(Call call, IOException error) {
                owner.post(() -> {
                    if (!current() || opening != call) return;
                    finishOpen(call, null, null);
                    // Only a failed transport during reconnect may retry OPEN. Never replay SEND or lease.
                    if (current() && attempts > 0 && attempts < 3 && opening == null)
                        owner.postDelayed(reconnect, 1000L << attempts++);
                });
            }

            @Override public void onResponse(Call call, Response response) {
                try (Response owned = response) {
                    String body = DirectAdmissionHttp.success(owned);
                    var scope = roomCalls == null || body == null ? null : resolveCalls(scoped, body);
                    owner.post(() -> finishOpen(call, body, scope));
                } catch (IOException failed) {
                    onFailure(call, failed);
                }
            }
        });
    }

    // A failed optional capability lookup must not grant calling or prevent legacy messaging.
    private com.nexa.chat.feature.messaging.advanced.ChatAdmission resolveCalls(OkHttpClient scoped, String body) {
        try {
            var opened = new DirectAdmissionHttp(body, peer);
            var sid = auth.serverSessionId(user, epoch).orElseThrow(IllegalStateException::new);
            return CallDiscovery.resolve(scoped, base, opened,
                    new com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Scope(user, epoch, sid));
        } catch (IOException | RuntimeException unavailable) {
            return null;
        }
    }

    private void finishOpen(Call call, String body, com.nexa.chat.feature.messaging.advanced.ChatAdmission callScope) {
        if (!current() || opening != call) return;
        opening = null;
        if (body == null) {
            state = DirectRealtimeClient.State.RECOVERY_REQUIRED;
            publish();
            return;
        }
        try {
            var opened = new DirectAdmissionHttp(body, peer);
            UUID conversation = opened.id;
            UUID authority = opened.authority;
            if (expectedGrant != null && !expectedGrant.equals(authority)) {
                close();
                return;
            }
            var accepted = chat.admit(conversation, authority);
            if (accepted == null) {
                close();
                return;
            }
            admission = accepted;
            photoConversation=conversation;
            photoGrant=authority;
            transport = new DirectRealtimeClient(
                    (account, scopeId) -> auth.scopedHttpClient(template, account, scopeId),
                    base, auth.sessions(), owner::post, new DirectRealtimeClient.Observer() {
                @Override public void onRetired() {
                    // observeRetirement already revoked this exact admission and its media.
                    if (admission == accepted) close();
                }

                @Override public void onState(DirectRealtimeClient.State updated) {
                    if (!accepted.accepts()) return;
                    state = updated;
                    refreshPhoto();
                    if (updated == DirectRealtimeClient.State.CLOSED) { close(); return; }
                    if (updated == DirectRealtimeClient.State.CONNECTING) rows.clear();
                    if (updated == DirectRealtimeClient.State.READY) {
                        if (reader != null) reader.negotiatedServing();
                        attempts = 0;
                        refreshBadge.run();
                    }
                    if (updated == DirectRealtimeClient.State.RECOVERY_REQUIRED) {
                        retireReader();
                        rows.clear();
                        chat.disconnect();
                        transport = null;
                        admission = null;
                        if (attempts < 3) owner.postDelayed(reconnect, 1000L << attempts++);
                    }
                    publish();
                }

                @Override public void onPremiumEvent(String text) {
                    if (reader() != null && accepted.accepts()) reader.event(text, true);
                    if (admission==accepted && accepted.accepts() && com.nexa.chat.BuildConfig.STAGE_PEER_AVATAR) {
                        try {
                            var event=com.google.gson.JsonParser.parseString(text).getAsJsonObject();
                            if ("SUMMARY_CHANGED".equals(event.get("kind").getAsString())
                                    && conversation.toString().equals(event.get("conversationId").getAsString())
                                    && authority.toString().equals(event.get("lineage").getAsString())) refreshPhoto();
                        } catch(RuntimeException malformed) { clearPhoto(); }
                    }
                }

                @Override public void onHistoryComplete(List<JSONObject> persisted) {
                    if (reader == null || !accepted.accepts()) return;
                    var ordered = new TreeMap<Long, UUID>();
                    try {
                        for (var item : persisted) {
                            long seq = Long.parseLong(item.getString("serverSequence"));
                            if (ordered.put(seq, UUID.fromString(item.getString("messageId"))) != null) {
                                retireReader();
                                return;
                            }
                        }
                        reader.reconcile(conversation, authority, persisted);
                        reader.history(conversation, authority, null, ordered);
                        if (state == DirectRealtimeClient.State.READY && accepted.accepts()) publish();
                    } catch (JSONException | IllegalArgumentException invalid) { retireReader(); }
                }

                @Override public void onMessage(JSONObject message) {
                    if (state == DirectRealtimeClient.State.READY && accepted.accepts()) refreshBadge.run();
                    accepted.deliver(() -> project(conversation, com.google.gson.JsonParser.parseString(
                            message.toString()).getAsJsonObject()));
                }

                @Override public void onSettlement(UUID key, DirectRealtimeClient.Settlement updated) {
                    if (accepted.settle(key, updated)) publish();
                }
            }, conversation, accepted, pending.operation());
            accepted.own(transport::close);
            transport.scopeHistory = request -> {
                if (reader != null && accepted.accepts()) reader.scopedHistory(request, conversation, authority);
            };
            if (reader != null) {
                var ownerTransport = transport;
                reader.onTypedCommit(() -> {
                    if (ownerTransport == transport && accepted.accepts()) ownerTransport.committedHint();
                });
            }
            transport.tools = tools();
            transport.currentTimeline = (lineage, visibility) -> accepted.accepts()
                    && reader != null && reader.premiumSocket() && authority.equals(lineage)
                    && reader.admission() != null
                    && Long.toString(reader.admission().visibility).equals(visibility);
            transport.servingPremium = reader != null && reader.premiumSocket();
            if (callScope != null && transport.tools == null && accepted.permitsCall(callScope)
                    && auth.serverSessionId(user, epoch).filter(callScope.session.sessionId()::equals).isPresent()) {
                transport.roomCalls = roomCalls;
                transport.callScope = callScope;
            } else if (roomCalls != null) roomCalls.disconnected(false);
            transport.connect();
        } catch (IllegalArgumentException malformed) {
            state = DirectRealtimeClient.State.RECOVERY_REQUIRED;
            publish();
        }
    }

    public boolean send(String body) {
        if (admission == null || !admission.accepts() || transport == null || pending.operation() != null
                || state != DirectRealtimeClient.State.READY || body.trim().isEmpty()
                || body.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 16000) {
            return false;
        }
        var operation = admission.begin(body);
        if (operation == null) return false;
        if (!transport.send(operation)) {
            pending.settle(operation.clientMessageId(), DirectRealtimeClient.Settlement.AMBIGUOUS);
            publish();
        }
        return true;
    }

    public void retry() {
        if (!current()) return;
        if (state == DirectRealtimeClient.State.RECOVERY_REQUIRED) {
            attempts = 0;
            connect();
        } else if (state == DirectRealtimeClient.State.READY && admission != null) {
            var operation = admission.retry();
            if (operation != null) transport.send(operation);
        }
    }

    // Optional visual metadata only. Ordering and admission still use the owner projection.
    private static java.time.Instant displayTime(com.google.gson.JsonObject message) {
        var time = message.get("createdAt");
        if (time == null || !time.isJsonPrimitive() || !time.getAsJsonPrimitive().isString()) return null;
        try { return java.time.Instant.parse(time.getAsString()); }
        catch (java.time.DateTimeException malformed) { return null; }
    }

    // Scoped HISTORY may disclose only the typed envelope. A missing TEXT body
    // or malformed attachment list is still a protocol error.
    static boolean metadataOnly(com.google.gson.JsonObject message) {
        if (!message.has("type") || message.has("body") || message.has("attachments")) return false;
        String type = GroupChatWire.string(message, "type");
        return "VOICE".equals(type) || "LOCATION".equals(type) || "MEDIA".equals(type);
    }

    private void project(UUID room, com.google.gson.JsonObject message) {
        try {
            long sequence = Long.parseLong(GroupChatWire.string(message, "serverSequence"));
            UUID id = GroupChatWire.uuid(message, "messageId");
            var previous = rows.get(sequence);
            if (previous != null && !previous.id.equals(id)) { close(); return; }
            boolean media = "MEDIA".equals(message.has("type") ? GroupChatWire.string(message, "type") : "");
            if (media && !MessagingFeatures.MEDIA) {
                // Maintain the canonical slot while the attachment gate is closed.
                if(room==null || !room.equals(GroupChatWire.uuid(message,"conversationId"))){close();return;}
                UUID sender=GroupChatWire.uuid(message,"senderId");
                rows.put(sequence,new Row(id,user.equals(sender),null,java.util.Collections.emptyList(),
                        displayTime(message),null,null,sender,sequence));
                publish();
                return;
            }
            boolean envelope = metadataOnly(message);
            if (envelope && (room == null || !room.equals(GroupChatWire.uuid(message, "conversationId")))) {
                close();
                return;
            }
            var files = media && !envelope ? DirectMediaRest.projection(GroupChatWire.uuid(message, "conversationId"), message)
                    : java.util.Collections.<AttachmentMetadata>emptyList();
            UUID sender = GroupChatWire.uuid(message, "senderId");
            rows.put(sequence, new Row(id, user.equals(sender),
                    envelope ? null : GroupChatWire.string(message, "body"), files, displayTime(message),
                    GroupChatWire.optionalId(message, "replyToMessageId"),
                    GroupChatWire.optionalId(message, "clientMessageId"),sender,sequence));
            if (reader != null && admission != null && admission.accepts() && expectedGrant != null) {
                reader.directMessage(expectedConversation, expectedGrant, sequence, id);
                if (!envelope) reader.received(expectedConversation, expectedGrant, id, sender);
            }
            publish();
        } catch (RuntimeException invalid) { close(); }
    }

    private final Runnable mediaUpdated=this::publish;

    // Preserve canonical identity, reply and receipt bindings. Only R1 supplies DIRECT file metadata.
    void restoreMedia(Row original, com.google.gson.JsonObject dto) {
        if (!presentationReady() || reader == null || !reader.active()
                || rows.get(original.sequence)!=original || !original.attachments.isEmpty()
                || !com.nexa.chat.feature.messaging.inbox.TypedRows.fallback(original.text)) return;
        var files=DirectMediaRest.projection(expectedConversation,dto);
        if(files.isEmpty())throw new IllegalArgumentException("Missing metadata");
        var caption=GroupChatWire.string(dto,"body");
        rows.put(original.sequence,new Row(original.id,original.own,caption,files,original.displayedAt,
                original.replyToMessageId,original.clientMessageId,original.sender,original.sequence));
        reader.received(expectedConversation,expectedGrant,original.id,original.sender);
        owner.removeCallbacks(mediaUpdated);
        owner.post(mediaUpdated);
    }

    DirectMediaComposer composer(java.nio.file.Path cache, java.util.concurrent.Executor worker) {
        if (!MessagingFeatures.MEDIA || admission == null || !admission.accepts()
                || state != DirectRealtimeClient.State.READY) return null;
        var client = admission.mediaClient();
        if (client == null) {
            client = MediaTransferClient.bind(auth, template, base, cache, user, epoch,
                    java.util.concurrent.ForkJoinPool.commonPool());
            try { bindMedia(client, java.util.concurrent.ForkJoinPool.commonPool()); }
            catch (RuntimeException invalid) { client.close(); return null; }
        }
        return new DirectMediaComposer(admission, client, worker, owner::post, this::uploadMedia, this::submitMedia);
    }

    boolean uploadMedia(MediaTransferClient client, List<MediaTransferClient.Upload> uploads,
                        java.util.concurrent.Executor worker, java.util.function.Consumer<DirectMediaRest> ready,
                        java.util.function.Consumer<IOException> failure) {
        return MessagingFeatures.MEDIA && state == DirectRealtimeClient.State.READY && admission != null
                && DirectMediaRest.upload(admission, client, uploads, worker, owner::post, ready, failure);
    }

    boolean downloadMedia(MediaTransferClient client, AttachmentMetadata file, java.util.concurrent.Executor worker,
                          java.util.function.Consumer<MediaTransferClient.Download> ready,
                          java.util.function.Consumer<IOException> failure) {
        return MessagingFeatures.MEDIA && state == DirectRealtimeClient.State.READY && admission != null
                && rows.values().stream().anyMatch(row -> row.attachments.contains(file))
                && DirectMediaRest.download(admission, client, file, worker, owner::post, ready, failure);
    }

    boolean submitMedia(DirectMediaRest operation, MediaTransferClient client, java.util.concurrent.Executor worker,
                        java.util.function.Consumer<DirectMediaRest.Outcome> result) {
        return MessagingFeatures.MEDIA && state == DirectRealtimeClient.State.READY && admission != null
                && operation.submit(admission, client, worker, owner::post, result, message -> project(expectedConversation, message));
    }

    /** Dedicated client for this admission only. */
    void bindMedia(com.nexa.chat.feature.messaging.media.MediaTransferClient client,
            java.util.concurrent.Executor cleanup) {
        if (admission == null || state != DirectRealtimeClient.State.READY) {
            throw new IllegalStateException("DIRECT admission required");
        }
        admission.bindMedia(client, cleanup);
    }

    boolean current() {
        return !closed && chat.current();
    }

    /** Main thread. Only for authoritative retirement of this specific DIRECT grant. */
    public boolean retireAuthority(UUID account, UUID session, UUID conversation, UUID authority) {
        if (!chat.retire(account, session, conversation, authority)) return false;
        close();
        return true;
    }

    private void publish() {
        if (current()) changes.setValue(new Snapshot(new ArrayList<>(rows.values()), state,
                pending.settlement(), pending.operation() == null ? null : pending.operation().body()));
    }

    @Override public void close() {
        if (closed) return;
        closed = true;
        photoScreen(null);
        owner.removeCallbacks(mediaUpdated);
        refreshBadge = () -> {};
        calls.close();
        if (roomCalls != null) roomCalls.disconnected(false);
        retireReader();
        scope.close();
        owner.removeCallbacks(reconnect);
        if (opening != null) opening.cancel();
        chat.close();
        admission = null;
        transport = null;
        opening = null;
        rows.clear();
        changes.setValue(new Snapshot(java.util.Collections.emptyList(),
                DirectRealtimeClient.State.CLOSED, null, null));
        template.dispatcher().cancelAll();
        // Closing idle TLS sockets may write close_notify. Only queue this model's private pool.
        Runnable evict = template.connectionPool()::evictAll;
        try {
            template.dispatcher().executorService().execute(evict);
        } catch (java.util.concurrent.RejectedExecutionException stopped) {
            // A stopped dispatcher must not force TLS cleanup onto the UI thread.
            Thread cleanup = new Thread(evict, "nexa-direct-pool-close");
            cleanup.setDaemon(true);
            cleanup.start();
        }
    }

    @Override protected void onCleared() { close(); }
}
