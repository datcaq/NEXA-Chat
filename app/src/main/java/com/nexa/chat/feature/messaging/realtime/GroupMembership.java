package com.nexa.chat.feature.messaging.realtime;

import java.util.*;
import java.util.function.BooleanSupplier;
import com.nexa.chat.feature.messaging.realtime.GroupChatWire.*;

/**
 * One instance per independently verified account/session, group, period and revision.
 * Never recycle an instance on rejoin. The host supplies a monotonic session guard.
 * No production binding until the authority and boundary contract is approved.
 */
final class GroupMembership {
    enum HistoryState { UNKNOWN, AVAILABLE, LEGACY_UNAVAILABLE }
    enum Messaging { UNKNOWN, DENIED, ALLOWED }
    enum Lifecycle { UNKNOWN, ACTIVE, RETIRED }
    enum Failure { LEGACY_HISTORY, INVALID_CURSOR, MEMBERSHIP, CONCEALED, AUTHENTICATION, AUTHORITY }

    // Local capabilities. Identity (including after a reconnect) matters even for equal wire IDs.
    static final class Page {
        final String cursor;
        final int limit;
        private Page(String cursor, int limit) { this.cursor = cursor; this.limit = limit; }
    }

    static final class Subscription {
        final UUID id;
        private final Long watermark;
        private Subscription(UUID id, Long watermark) { this.id = id; this.watermark = watermark; }
    }

    static final class Pending {
        final UUID clientId;
        private Pending(UUID id) { clientId = id; }
    }

    private static final int CAPACITY = 10_000;
    private final UUID group;
    private final BooleanSupplier currentSession;
    private final Long firstVisible;
    private final Long deliveryFloor;
    private final Messaging messaging;
    private HistoryState history;
    private Lifecycle lifecycle;
    private boolean owner;
    private Object generation;
    private Subscription subscription;
    private boolean serverFiltered;
    private final Map<UUID, Pending> sends = new HashMap<>();
    private final TreeMap<Long, Message> rows = new TreeMap<>();
    private final Map<UUID, Long> positions = new HashMap<>();
    private final Set<UUID> liveIds = new HashSet<>();
    private final Set<String> cursors = new HashSet<>();
    private Long snapshot;
    private Page page;
    private Failure failure;
    private boolean needsHistoryAdmission;

    GroupMembership(UUID group, BooleanSupplier currentSession, Lifecycle lifecycle,
                    HistoryState history, Messaging messaging, Long firstVisible, Long deliveryFloor) {
        this.group = Objects.requireNonNull(group);
        this.currentSession = Objects.requireNonNull(currentSession);
        this.lifecycle = Objects.requireNonNull(lifecycle);
        this.history = Objects.requireNonNull(history);
        this.messaging = Objects.requireNonNull(messaging);
        this.firstVisible = firstVisible;
        this.deliveryFloor = deliveryFloor;
    }

    private boolean active() {
        if (!currentSession.getAsBoolean()) retire();
        return lifecycle == Lifecycle.ACTIVE;
    }

    // Call only after fresh admission for this same authority. Disconnect immediately fences work.
    synchronized Object connected() {
        disconnect(generation);
        if (!active()) return null;
        needsHistoryAdmission = false;
        return generation = new Object();
    }

    synchronized void disconnect(Object expected) {
        if (expected != generation) return;
        serverFiltered = false;
        generation = null;
        subscription = null;
        sends.clear();
        endChain();
    }

    synchronized boolean revoked(Object expected) {
        if (!current(expected)) return false;
        retire();
        return true;
    }

    synchronized boolean revokedSubscription(Subscription expected) {
        if (!close(expected)) return false;
        retire();
        return true;
    }

    synchronized void retire() {
        lifecycle = Lifecycle.RETIRED;
        disconnect(generation);
        rows.clear();
        positions.clear();
        liveIds.clear();
        owner = false;
    }

    private boolean current(Object expected) {
        return active() && expected != null && expected == generation;
    }

    synchronized boolean canMessage(Object expected) {
        return current(expected) && messaging == Messaging.ALLOWED
                && (serverFiltered || deliveryFloor != null && deliveryFloor > 0);
    }

    synchronized boolean canRead(Object expected) {
        return current(expected) && history == HistoryState.AVAILABLE
                && firstVisible != null && firstVisible > 0;
    }

    synchronized void transfer(Object expected, boolean nowOwner) {
        if (current(expected)) owner = nowOwner;
    }

    synchronized boolean isOwner(Object expected) { return current(expected) && owner; }

    synchronized Pending send(Object expected, UUID clientId) {
        if (!canMessage(expected) || clientId == null || sends.size() >= CAPACITY
                || sends.containsKey(clientId)) return null;
        Pending pending = new Pending(clientId);
        sends.put(clientId, pending);
        return pending;
    }

    synchronized boolean ack(Pending pending, Ack ack) {
        return ack != null && pending != null && pending.clientId.equals(ack.clientMessageId)
                && visible(Long.parseLong(ack.serverSequence)) && complete(pending);
    }

    synchronized boolean complete(Pending pending) {
        return active() && pending != null && sends.remove(pending.clientId, pending);
    }

    synchronized Subscription subscribe(Object expected, UUID id, long watermark) {
        if (!canMessage(expected) || id == null || watermark < 0) return null;
        return subscription = new Subscription(id, watermark);
    }

    synchronized boolean close(Subscription expected) {
        if (!active() || expected == null || subscription != expected) return false;
        subscription = null;
        serverFiltered = false;
        return true;
    }

    // G14 samples liveAfter under the server lock. A verified binding carries no client watermark.
    synchronized Subscription serverBinding(Object token, UUID id) {
        if (!current(token) || id == null || messaging != Messaging.ALLOWED || !canRead(token)
                || deliveryFloor != null || subscription != null) return null;
        serverFiltered = true;
        return subscription = new Subscription(id, null);
    }

    private boolean visible(long sequence) {
        return (serverFiltered || deliveryFloor != null && sequence >= deliveryFloor)
                && (firstVisible == null || sequence >= firstVisible);
    }

    // Check at dispatch/cache mutation, even if decoding already succeeded before queueing.
    synchronized boolean live(Subscription expected, Message message) {
        if (!active() || expected == null || expected != subscription) return false;
        long seq = Long.parseLong(message.serverSequence);
        if (!visible(seq) || (expected.watermark != null && seq <= expected.watermark) || !compatible(message, seq, rows, positions))
            return false;
        rows.put(seq, message);
        positions.put(message.messageId, seq);
        return liveIds.add(message.messageId);
    }

    synchronized Page start(Object expected, int limit, Long snapshotWatermark) {
        if (needsHistoryAdmission || !canRead(expected) || page != null || limit < 1 || limit > 100
                || (snapshotWatermark != null && snapshotWatermark < 0)) return null;
        snapshot = snapshotWatermark;
        return page = new Page(null, limit);
    }

    synchronized Page next(Object expected) { return canRead(expected) ? page : null; }

    private void endChain() {
        page = null;
        snapshot = null;
        cursors.clear();
    }

    synchronized Failure failure() { return failure; }

    synchronized boolean failed(Page expected, Failure reason) {
        if (!active() || expected == null || page != expected) return false;
        endChain();
        failure = Objects.requireNonNull(reason);
        switch (reason) {
            case LEGACY_HISTORY:
                history = HistoryState.LEGACY_UNAVAILABLE;
                rows.values().removeIf(row -> !liveIds.contains(row.messageId));
                positions.keySet().retainAll(liveIds);
                break;
            case INVALID_CURSOR:
                needsHistoryAdmission = true;
                break; // No automatic retry. Require explicit fresh admission.
            default:
                retire(); // Fail closed locally without asserting why a resource was concealed.
        }
        return true;
    }

    synchronized boolean accept(Page expected, History result) {
        if (!active() || expected == null || page != expected) return false;
        String token = result.nextCursor;
        if (result.items.size() > page.limit || (token != null &&
                (token.isEmpty() || cursors.size() >= CAPACITY || !cursors.add(token)))) {
            endChain();
            return false;
        }
        // Stage only this page so a bad final item cannot publish a partial response.
        Map<Long, Message> batch = new HashMap<>();
        Map<UUID, Long> ids = new HashMap<>();
        for (Message item : result.items) {
            long seq = Long.parseLong(item.serverSequence);
            if (seq < firstVisible || (snapshot != null && seq > snapshot)
                    || !compatible(item, seq, rows, positions) || !compatible(item, seq, batch, ids)) {
                endChain();
                return false;
            }
            if (!rows.containsKey(seq)) {
                batch.put(seq, item);
                ids.put(item.messageId, seq);
            }
        }
        if (rows.size() + batch.size() > CAPACITY) {
            endChain();
            return false;
        }
        rows.putAll(batch);
        positions.putAll(ids);
        if (token == null) endChain();
        else page = new Page(token, expected.limit);
        return true;
    }

    private boolean compatible(Message item, long seq, Map<Long, Message> data, Map<UUID, Long> ids) {
        if (!group.equals(item.conversationId)) return false;
        Message old = data.get(seq);
        if (old == null) return data.size() < CAPACITY && !ids.containsKey(item.messageId);
        return old.messageId.equals(item.messageId) && old.senderUserId.equals(item.senderUserId)
                && old.createdAt.equals(item.createdAt) && old.body.equals(item.body);
    }

    synchronized List<Message> render() {
        return active() ? new ArrayList<>(rows.values()) : Collections.emptyList();
    }
}
