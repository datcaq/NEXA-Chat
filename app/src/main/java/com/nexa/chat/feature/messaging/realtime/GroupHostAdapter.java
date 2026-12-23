package com.nexa.chat.feature.messaging.realtime;

import com.nexa.chat.feature.groups.GroupsAccountScope;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * One UI-thread owner per account scope and GROUP screen. Never store a screen in a
 * registry. Invalidate before switching accounts or destroying the host.
 */
public final class GroupHostAdapter {
    enum Reason { OPEN, FOREGROUND, RECONNECT }

    // Only TV2 can install a resolver. The public factory has no approved backend yet.
    interface Resolver {
        default void stop() {}
        void resolve(GroupsAccountScope account, UUID group, Reason reason, Request request);
    }

    public static GroupHostAdapter create(GroupsAccountScope account, UUID group) {
        return new GroupHostAdapter(account, group, (scope, id, reason, request) -> request.deny());
    }

    /** TV1 bridge. Requires exclusive ownership of this session's socket. */
    public static GroupHostAdapter scoped(GroupsAccountScope account, UUID group, UUID verifiedSession,
            com.nexa.chat.feature.auth.session.ForegroundAuthSession auth, okhttp3.OkHttpClient client,
            okhttp3.HttpUrl origin, java.util.concurrent.Executor ui) {
        if (!MessagingFeatures.GROUP || verifiedSession == null || !account.hasAccess()
                || !auth.isCurrentScope(account.userId(), account.epoch())) return create(account, group);
        return new GroupHostAdapter(account, group,
                GroupIntegration.scoped(account, verifiedSession, auth, client, origin, ui));
    }

    public void bindReader(com.nexa.chat.feature.messaging.inbox.ReadCursorClient reader) {
        checkThread();
        if (resolver instanceof GroupIntegration) ((GroupIntegration) resolver).reader = reader;
    }

    public enum SendStatus {
        LOCAL_REJECTED, DISPATCHED_UNCONFIRMED, PERSISTED_ACK, SERVER_REJECTED,
        OUTCOME_UNKNOWN, RETIRED_OR_CANCELLED
    }

    public interface SendObserver {
        void changed(UUID clientMessageId, SendStatus status);
    }

    private SendObserver observer;
    private Object registration;

    /** UI thread. Replaces the observer for future submissions. Run the returned detach on UI. */
    public Runnable observeSends(SendObserver listener) {
        checkThread();
        if (!active()) return () -> {};
        observer = Objects.requireNonNull(listener);
        Object token = registration = new Object();
        return () -> {
            checkThread();
            if (registration == token) {
                registration = null;
                observer = null;
            }
        };
    }

    /** Snapshot for manual draft comparison within this account and group only. */
    public Optional<UUID> verifiedMembershipPeriod() {
        checkThread();
        if (!active() || current == null || !(resolver instanceof GroupIntegration)) return Optional.empty();
        return Optional.ofNullable(((GroupIntegration) resolver).period());
    }

    /** True means dispatched only. Observer notifications can occur before return. */
    public boolean sendText(String text) { return submit(text, false); }

    /** Explicit alternative for a new operation. Never fall back after ambiguous dispatch. */
    public boolean sendTextRest(String text) { return submit(text, true); }

    private boolean submit(String text, boolean rest) {
        checkThread();
        if (!active()) return false;
        UUID key = UUID.randomUUID();
        Object token = registration;
        Consumer<SendStatus> notify = status -> {
            checkThread();
            if (token == null || registration != token || !active()) return;
            try { observer.changed(key, status); }
            catch (RuntimeException ignored) { /* A UI listener cannot change transport settlement. */ }
        };
        if (current != null && resolver instanceof GroupIntegration
                && ((GroupIntegration) resolver).send(text, key, rest, notify)) return true;
        notify.accept(SendStatus.LOCAL_REJECTED);
        return false;
    }

    private final Thread ui = Thread.currentThread();
    private final UUID group;
    private GroupsAccountScope account;
    private GroupsAccountScope.Registration closed;
    private GroupsAccountScope.Registration access;
    private Resolver resolver;
    private Request pending;
    private GroupConversation current;

    GroupHostAdapter(GroupsAccountScope account, UUID group, Resolver resolver) {
        this.group = Objects.requireNonNull(group);
        this.resolver = Objects.requireNonNull(resolver);
        this.account = Objects.requireNonNull(account);
        closed = account.onClosed(this::invalidate);
        try {
            access = account.onAccessChanged(() -> {
                if (!account.hasAccess()) invalidate();
            });
        } catch (RuntimeException failure) {
            closed.close();
            throw failure;
        }
    }

    public void open(Consumer<Optional<GroupPresentation>> result) {
        request(Reason.OPEN, result);
    }

    public void foreground(Consumer<Optional<GroupPresentation>> result) {
        request(Reason.FOREGROUND, result);
    }

    public void reconnect(Consumer<Optional<GroupPresentation>> result) {
        request(Reason.RECONNECT, result);
    }

    private void checkThread() {
        if (Thread.currentThread() != ui) throw new IllegalStateException("Use GROUP UI thread");
    }

    private boolean active() {
        return account != null && account.hasAccess();
    }

    private void request(Reason reason, Consumer<Optional<GroupPresentation>> result) {
        checkThread();
        Objects.requireNonNull(result);
        if (!active()) {
            invalidate();
            result.accept(Optional.empty());
            return;
        }
        Request previous = pending;
        Request next = new Request(result);
        pending = next;
        if (previous != null) previous.cancel();
        if (pending != next) return;
        // Even during a refresh no previously authorized rows or SEND remain usable.
        retirePresentation();
        if (pending != next) return; // clear() may have torn down the host
        try {
            resolver.resolve(account, group, reason, next);
        } catch (RuntimeException failure) {
            if (pending == next) invalidate();
            throw failure;
        }
    }

    private void retirePresentation() {
        GroupConversation old = current;
        current = null;
        if (old != null) old.invalidate();
    }

    /** Terminal. Releases view, pending result consumer and account registrations. */
    public void invalidate() {
        checkThread();
        if (account == null) return;
        registration = null;
        observer = null;
        account = null;
        Request previous = pending;
        pending = null;
        if (previous != null) previous.cancel();
        resolver.stop();
        resolver = null;
        closed.close();
        access.close();
        closed = access = null;
        retirePresentation();
    }

    /** One-shot response capability. Never exposed to host callers. */
    final class Request {
        private Consumer<Optional<GroupPresentation>> callback;
        private Runnable cancellation;

        void onCancel(Runnable action) {
            checkThread();
            if (pending != this) action.run();
            else if (cancellation != null) throw new IllegalStateException("Already bound");
            else cancellation = Objects.requireNonNull(action);
        }

        private void cancel() {
            discard();
            callback = null;
            Runnable action = cancellation;
            cancellation = null;
            if (action != null) {
                try { action.run(); }
                catch (RuntimeException ignored) { /* Physical cancellation is best effort. */ }
            }
        }

        // Worker completions must cross the UI queue before inspecting host state.
        void dispatch(java.util.concurrent.Executor uiQueue, Consumer<Request> completion) {
            uiQueue.execute(() -> {
                checkThread();
                if (pending != this) return;
                if (!active()) invalidate();
                else completion.accept(this);
            });
        }

        private Request(Consumer<Optional<GroupPresentation>> callback) {
            this.callback = callback;
        }

        void deny() {
            checkThread();
            if (pending != this) return;
            if (!active()) { invalidate(); return; }
            discard();
            finish(null);
        }

        // Call only after verifying the current authority and subscription.
        GroupConversation.Link verified(GroupMembership.HistoryState history,
                                        GroupMembership.Messaging messaging,
                                        Long firstVisible, Long deliveryFloor) {
            var link = stage(history, messaging, firstVisible, deliveryFloor);
            return link != null && publish() ? link : null;
        }

        private GroupConversation staged;

        GroupConversation.Link stage(GroupMembership.HistoryState history, GroupMembership.Messaging messaging,
                                     Long firstVisible, Long deliveryFloor) {
            checkThread();
            if (pending != this) return null;
            if (!active()) {
                invalidate();
                return null;
            }
            GroupConversation owner = new GroupConversation(group, GroupHostAdapter.this::active,
                    history, messaging, firstVisible, deliveryFloor);
            GroupConversation.Link link = owner.admitted();
            if (link == null || pending != this || !active()) {
                owner.invalidate();
                if (pending == this) invalidate();
                return null;
            }
            staged = owner;
            return link;
        }

        boolean publish() {
            checkThread();
            if (pending != this || staged == null || !active()) return false;
            GroupConversation candidate = staged;
            staged = null;
            current = candidate;
            finish(candidate);
            return current == candidate;
        }

        // Keep the original host callback and replace only the obsolete admission.
        boolean restart(Runnable cancel) {
            checkThread();
            if (pending != this || !active()) return false;
            discard();
            cancellation = Objects.requireNonNull(cancel);
            return true;
        }

        private void discard() {
            GroupConversation candidate = staged;
            staged = null;
            if (candidate != null) candidate.invalidate();
        }

        private void finish(GroupConversation value) {
            Consumer<Optional<GroupPresentation>> result = callback;
            cancellation = null;
            callback = null;
            pending = null;
            result.accept(Optional.ofNullable(value));
        }
    }
}
