package com.nexa.chat.feature.messaging.realtime;

import java.util.Collections;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/**
 * UI-thread reducer between the GROUP transport callbacks and an attached host.
 * Only TV2's admission adapter may construct it. No wire identity is inferred here.
 */
final class GroupConversation implements GroupPresentation {
    private final Thread ui = Thread.currentThread();
    private final BooleanSupplier session;
    private final GroupMembership membership;
    private final Set<GroupMembership.Pending> pending = new HashSet<>();
    private Screen screen;
    private Object connection;
    private boolean retired;

    GroupConversation(UUID group, BooleanSupplier session, GroupMembership.HistoryState history,
                      GroupMembership.Messaging messaging, Long firstVisible, Long deliveryFloor) {
        this.session = Objects.requireNonNull(session);
        membership = new GroupMembership(group, session, GroupMembership.Lifecycle.ACTIVE,
                history, messaging, firstVisible, deliveryFloor);
    }

    private void checkThread() {
        if (Thread.currentThread() != ui) throw new IllegalStateException("Use GROUP UI thread");
    }

    private boolean active() {
        checkThread();
        if (!retired && !session.getAsBoolean()) invalidate();
        return !retired;
    }

    @Override public Binding attach(View view) {
        checkThread();
        Objects.requireNonNull(view);
        if (screen != null) screen.detach();
        Screen next = new Screen(view);
        if (!active()) {
            view.clear();
            next.target = null;
            return next;
        }
        screen = next;
        next.redraw();
        return next;
    }

    private final class Screen implements Binding {
        private View target;

        Screen(View target) { this.target = target; }

        @Override public void redraw() {
            checkThread();
            if (screen != this) return;
            if (!active() || connection == null) {
                if (target != null) target.clear();
                return;
            }
            var rows = membership.render();
            boolean history = membership.canRead(connection);
            boolean messaging = membership.canMessage(connection);
            if (active() && screen == this) {
                target.replace(Collections.unmodifiableList(rows), history, messaging, pending.size());
            }
        }

        @Override public void detach() {
            checkThread();
            if (screen != this) return;
            screen = null;
            View old = target;
            target = null;
            old.clear();
        }
    }

    private void refresh() {
        if (screen != null) screen.redraw();
    }

    @Override public void invalidate() {
        checkThread();
        if (retired) return;
        retired = true;
        connection = null;
        pending.clear();
        membership.retire();
        if (screen != null) screen.detach();
    }

    /** Fresh verification of the identical period and revision only. */
    Link admitted() {
        if (!active()) return null;
        pending.clear();
        connection = membership.connected();
        Link link = connection == null ? null : new Link(connection);
        refresh();
        return link;
    }

    /** Capture this handle when scheduling work, never look up a replacement at dispatch. */
    final class Link {
        private final Object token;
        private Link(Object token) { this.token = token; }

        boolean current() { return active() && connection == token; }

        void disconnected() {
            if (!current()) return;
            membership.disconnect(token);
            pending.clear();
            connection = null;
            refresh();
        }

        GroupMembership.Page first(int limit, Long snapshot) {
            return current() ? membership.start(token, limit, snapshot) : null;
        }

        GroupMembership.Page next() {
            return current() ? membership.next(token) : null;
        }

        boolean history(GroupMembership.Page request, GroupChatWire.History page) {
            if (!stageHistory(request, page)) return false;
            refresh();
            return true;
        }

        boolean stageHistory(GroupMembership.Page request, GroupChatWire.History page) {
            return current() && membership.accept(request, page);
        }

        void redrawHistory() { if (current()) refresh(); }

        boolean failed(GroupMembership.Page request, GroupMembership.Failure failure) {
            if (!current() || !membership.failed(request, failure)) return false;
            if (failure == GroupMembership.Failure.INVALID_CURSOR
                    || failure == GroupMembership.Failure.LEGACY_HISTORY) refresh();
            else invalidate();
            return true;
        }

        GroupMembership.Pending beginSend(UUID id) {
            if (!current()) return null;
            var operation = membership.send(token, id);
            if (operation != null) {
                pending.add(operation);
                refresh();
            }
            return operation;
        }

        boolean ack(GroupMembership.Pending operation, GroupChatWire.Ack ack) {
            if (!current() || !membership.ack(operation, ack)) return false;
            pending.remove(operation);
            refresh();
            return true;
        }

        private Object admission;

        Object requestSubscription() {
            if (!current() || !membership.canMessage(token)) return null;
            return admission = new Object();
        }

        GroupMembership.Subscription subscribed(Object request, UUID id, long liveAfter) {
            if (!current() || request == null || request != admission) return null;
            admission = null;
            return membership.subscribe(token, id, liveAfter);
        }

        GroupMembership.Subscription serverBinding(UUID id) {
            if (!current()) return null;
            var result = membership.serverBinding(token, id);
            refresh();
            return result;
        }

        void suspend() { if (current()) invalidate(); }

        boolean live(GroupMembership.Subscription binding, GroupChatWire.Message row) {
            if (!current() || !membership.live(binding, row)) return false;
            refresh();
            return true;
        }

        boolean closed(GroupMembership.Subscription binding) {
            return current() && membership.close(binding);
        }

        boolean revoked(GroupMembership.Subscription binding) {
            if (!current() || !membership.revokedSubscription(binding)) return false;
            invalidate();
            return true;
        }
    }
}
