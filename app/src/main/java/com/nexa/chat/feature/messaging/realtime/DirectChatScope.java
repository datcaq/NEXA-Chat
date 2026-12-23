package com.nexa.chat.feature.messaging.realtime;

import com.nexa.chat.feature.messaging.media.MediaTransferClient;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;

/** One foreground DIRECT owner. All transitions and deliveries run on its serial executor. */
final class DirectChatScope implements AutoCloseable {
    private final UUID user, epoch;
    private final BooleanSupplier authenticated;
    private UUID conversation, grant;
    private boolean closed;
    private final java.util.Set<java.util.List<UUID>> retiredBeforeOpen = new java.util.HashSet<>();
    private Admission active;
    final PendingDirectSend pending = new PendingDirectSend();
    final DirectChatPresentationState presentation = new DirectChatPresentationState(this::current);

    DirectChatScope(UUID user, UUID epoch, UUID conversation, BooleanSupplier authenticated) {
        this.user = Objects.requireNonNull(user);
        this.epoch = Objects.requireNonNull(epoch);
        this.conversation = conversation;
        this.authenticated = authenticated;
    }

    boolean current() {
        return !closed && authenticated.getAsBoolean();
    }

    /** Invalidate old callbacks before cancellation. Keep ambiguity only for the same grant. */
    void disconnect() {
        Admission previous = active;
        active = null;
        var operation = pending.operation();
        if (operation != null) {
            pending.settle(operation.clientMessageId(), DirectRealtimeClient.Settlement.AMBIGUOUS);
        }
        if (previous != null) previous.release();
    }

    Admission admit(UUID id, UUID authority) {
        if (!current() || active != null || id == null || authority == null
                || conversation != null && !conversation.equals(id)) return null;
        if (retiredBeforeOpen.contains(java.util.Arrays.asList(id, authority)) || grant != null && !grant.equals(authority)) {
            // A different grant requires a new screen. Never transfer an old draft or SEND.
            close();
            return null;
        }
        retiredBeforeOpen.clear();
        conversation = id;
        grant = authority;
        active = new Admission();
        return active;
    }

    boolean retire(UUID account, UUID session, UUID id, UUID authority) {
        if (closed || !user.equals(account) || !epoch.equals(session) || id == null
                || authority == null || conversation != null && !id.equals(conversation)) return false;
        if (grant == null) {
            // The open response may still be queued. Only reject the exact retired pair.
            retiredBeforeOpen.add(java.util.Arrays.asList(id, authority));
            return false;
        }
        if (!authority.equals(grant)) return false;
        close();
        return true;
    }

    @Override public void close() {
        if (closed) return;
        closed = true;
        retiredBeforeOpen.clear();
        pending.clear();
        grant = null;
        disconnect();
        presentation.clear();
    }

    final class Admission {
        private Runnable cancel;
        private MediaTransferClient media;
        private Executor cleanup;

        void bindMedia(MediaTransferClient client, Executor worker) {
            if (media != null || !accepts()) throw new IllegalStateException("Inactive DIRECT admission");
            cleanup = Objects.requireNonNull(worker);
            client.bindDirect(user, epoch, conversation, grant);
            media = client;
        }

        MediaTransferClient mediaClient() { return accepts() ? media : null; }

        boolean owns(MediaTransferClient client) { return client != null && accepts() && media == client; }

        DirectMediaRest mediaOperation(java.util.List<com.nexa.chat.feature.messaging.media.AttachmentMetadata> uploads) {
            if (!owns(media)) throw new IllegalStateException("No media admission");
            return new DirectMediaRest(DirectChatScope.this, user, conversation, grant, uploads);
        }

        boolean accepts() { return active == this && current(); }

        private java.util.function.Predicate<com.google.gson.JsonObject> retirement;

        // Dormant until the owner approves the opt-in subscription extension.
        java.util.function.Predicate<com.google.gson.JsonObject> observeRetirement(UUID generation, UUID id) {
            if (!accepts()) throw new IllegalStateException("Inactive DIRECT admission");
            Objects.requireNonNull(generation);
            Objects.requireNonNull(id);
            return retirement = new java.util.function.Predicate<com.google.gson.JsonObject>() {
                @Override public boolean test(com.google.gson.JsonObject event) {
                    if (retirement != this || !accepts() || event == null || event.size() != 6) return false;
                    try {
                        if (!"subscription.retired".equals(GroupChatWire.string(event, "type"))
                                || !"1".equals(event.get("schemaVersion").toString())
                                || !"NOT_FOUND".equals(GroupChatWire.string(event, "code"))
                                || !conversation.equals(GroupChatWire.uuid(event, "conversationId"))
                                || !generation.equals(GroupChatWire.uuid(event, "connectionGeneration"))
                                || !id.equals(GroupChatWire.uuid(event, "subscriptionId"))) return false;
                    } catch (RuntimeException malformed) { return false; }
                    return retire(user, epoch, conversation, grant);
                }
            };
        }

        boolean matches(DirectChatScope owner, UUID sender, UUID thread, UUID authority) {
            return owner == DirectChatScope.this && accepts() && user.equals(sender)
                    && thread.equals(conversation) && authority.equals(grant);
        }

        boolean permitsCall(com.nexa.chat.feature.messaging.advanced.ChatAdmission chat) {
            return accepts() && user.equals(chat.session.account()) && epoch.equals(chat.session.epoch())
                    && conversation.equals(chat.conversation) && grant.equals(chat.lineage);
        }

        boolean permits(DirectRealtimeClient.Operation operation) {
            return accepts() && operation != null && operation.equals(pending.operation())
                    && grant.equals(operation.directAuthorityId());
        }

        void own(Runnable cleanup) {
            if (cancel != null || !accepts()) throw new IllegalStateException("Inactive DIRECT admission");
            cancel = Objects.requireNonNull(cleanup);
        }

        private void release() {
            if (media != null) media.retire(cleanup);
            media = null;
            cleanup = null;
            if (cancel != null) cancel.run();
            cancel = null;
        }

        DirectRealtimeClient.Operation begin(String body) {
            if (!accepts()) return null;
            return pending.begin(grant, body);
        }

        DirectRealtimeClient.Operation retry() {
            return accepts() && pending.settlement() == DirectRealtimeClient.Settlement.AMBIGUOUS
                    ? pending.operation() : null;
        }

        boolean settle(UUID key, DirectRealtimeClient.Settlement state) {
            return accepts() && pending.settle(key, state);
        }

        void deliver(Runnable action) {
            if (accepts()) action.run();
        }
    }
}
