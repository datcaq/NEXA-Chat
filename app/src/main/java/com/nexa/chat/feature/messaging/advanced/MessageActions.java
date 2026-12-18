package com.nexa.chat.feature.messaging.advanced;

import java.util.*;
import java.util.function.Supplier;

/**
 * UI-thread projection. Keep only message identities. Resolve quote text from the current
 * authorized rendering, never a saved copy. Null ports mean the feature is unavailable.
 */
public final class MessageActions implements AutoCloseable {
    public interface Replies {
        boolean submit(Pending operation);
        default void published(Row row) {}
        default boolean requiresLookup() { return false; }
    }

    public static final class Pending {
        public final ChatAdmission scope;
        public final UUID clientMessageId = UUID.randomUUID();
        public final UUID replyToMessageId;
        public final String body;

        private Pending(ChatAdmission scope, UUID target, String body) {
            this.scope = scope;
            this.replyToMessageId = target;
            this.body = body;
        }
    }

    public static final class Row {
        public final UUID messageId, replyToMessageId, clientMessageId;
        public final ChatAdmission scope;

        public Row(ChatAdmission scope, UUID messageId, UUID replyToMessageId, UUID clientMessageId) {
            this.scope = Objects.requireNonNull(scope);
            this.messageId = Objects.requireNonNull(messageId);
            this.replyToMessageId = replyToMessageId;
            this.clientMessageId = clientMessageId;
        }
    }

    private final ChatAdmission scope;
    private final Supplier<ChatAdmission> current;
    private final Replies replies;
    private final Map<UUID, Row> visible = new HashMap<>();
    private final Set<UUID> removed = new HashSet<>();
    public final ReactionRepository reactions;
    private UUID selected, acknowledged;
    private Pending pending;
    private Runnable redraw = () -> {};
    private boolean closed;

    public MessageActions(ChatAdmission scope, Supplier<ChatAdmission> current, Replies replies,
            ReactionRepository.Port reactionPort, Collection<String> confirmedEmoji) {
        this.scope = Objects.requireNonNull(scope);
        this.current = Objects.requireNonNull(current);
        this.replies = replies;
        reactions = new ReactionRepository(scope, this::contains, reactionPort, confirmedEmoji, () -> redraw.run());
    }

    public boolean current() {
        if (!closed && scope != current.get()) close();
        return !closed;
    }

    public ChatAdmission admission() { return scope; }

    public Row row(UUID message, UUID replyToMessageId, UUID operation) {
        return new Row(scope, message, replies != null && replies.requiresLookup() ? null : replyToMessageId, operation);
    }

    public void reload() {
        if (!current() || replies == null || !replies.requiresLookup()) return;
        List<Row> fresh = new ArrayList<>();
        for (Row existing : visible.values())
            fresh.add(row(existing.messageId, null, existing.clientMessageId));
        replaceVisible(fresh);
    }

    public void replaceVisible(List<Row> rows) {
        if (!history(scope, rows)) close();
    }

    public boolean belongsTo(UUID conversation, UUID lineage) {
        return current() && scope.conversation.equals(conversation) && scope.lineage.equals(lineage);
    }

    public void observe(Runnable listener) { redraw = Objects.requireNonNull(listener); }

    public boolean contains(UUID id) { return current() && visible.containsKey(id); }

    public boolean history(ChatAdmission owner, List<Row> rows) {
        if (!current() || owner != scope) return false;
        Map<UUID, Row> replacement = new HashMap<>();
        for (Row row : rows) {
            if (row.scope != scope || replacement.put(row.messageId, row) != null) return false;
        }
        for (UUID id : new HashSet<>(visible.keySet())) {
            if (!replacement.containsKey(id)) forget(id);
        }
        for (Row row : rows) {
            if (!removed.contains(row.messageId)) {
                visible.put(row.messageId, row);
                settle(row);
                if (replies != null) replies.published(row);
            }
        }
        redraw.run();
        return true;
    }

    public boolean live(Row row) {
        if (!current() || row.scope != scope || removed.contains(row.messageId)
                || visible.putIfAbsent(row.messageId, row) != null) return false;
        settle(row);
        if (replies != null) replies.published(row);
        redraw.run();
        return true;
    }

    /** Apply only to the exact rendering for which authorization was requested. */
    public void authorizeQuote(Row source, UUID target) {
        if (!current() || visible.get(source.messageId) != source) return;
        Row row = new Row(scope, source.messageId, target, source.clientMessageId);
        visible.put(row.messageId, row);
        settle(row);
        redraw.run();
    }

    public void replyResult(Pending request, UUID message, UUID target) {
        if (!current() || pending != request || request.scope != scope) return;
        Row existing = visible.get(message);
        if (existing != null && existing.clientMessageId != null
                && !existing.clientMessageId.equals(request.clientMessageId)) return;
        if (target == null || message == null) {
            if (existing != null) authorizeQuote(existing, null);
            clearPending();
            redraw.run();
        } else if (target.equals(request.replyToMessageId)) {
            // A confirmed REST reply is complete even when the lab emits no LIVE row.
            // HISTORY still needs its own authorized lookup. Never synthesize a bubble.
            if (acknowledged != null && !acknowledged.equals(message)) return;
            clearPending();
            redraw.run();
        }
    }

    public void hide(ChatAdmission owner, UUID id) {
        if (!current() || owner != scope) return;
        forget(id);
        redraw.run();
    }

    private void forget(UUID id) {
        visible.remove(id);
        removed.add(id);
        reactions.remove(id);
        if (id.equals(selected)) selected = null;
        if (pending != null && (id.equals(pending.replyToMessageId) || id.equals(acknowledged))) clearPending();
    }

    public UUID target(UUID message) {
        if (replies == null || !contains(message)) return null;
        UUID target = visible.get(message).replyToMessageId;
        return target != null && !target.equals(message) && contains(target) ? target : null;
    }

    public boolean canReply(UUID message) {
        return replies != null && pending == null && contains(message);
    }

    public void select(UUID message) {
        if (!current() || message != null && !canReply(message)) return;
        selected = message;
        redraw.run();
    }

    public UUID selected() { return current() ? selected : null; }
    public Pending pending() { return current() ? pending : null; }

    public boolean submit(String body) {
        if (selected == null || !canReply(selected) || body == null || body.trim().isEmpty()
                || body.indexOf(0) >= 0 || body.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 16000)
            return false;
        pending = new Pending(scope, selected, body);
        selected = null;
        if (!replies.submit(pending)) {
            if (current() && pending != null) selected = pending.replyToMessageId;
            clearPending();
            redraw.run();
            return false;
        }
        redraw.run();
        return true;
    }

    public boolean retry() {
        return pending != null && acknowledged == null && contains(pending.replyToMessageId)
                && replies.submit(pending);
    }

    public void ack(ChatAdmission owner, UUID clientId, UUID messageId) {
        if (!current() || scope != owner || pending == null || !pending.clientMessageId.equals(clientId)
                || acknowledged != null || removed.contains(messageId)) return;
        acknowledged = Objects.requireNonNull(messageId);
        Row row = visible.get(messageId);
        if (row != null) settle(row);
        redraw.run();
    }

    private void settle(Row row) {
        if (pending == null || !pending.replyToMessageId.equals(row.replyToMessageId)) return;
        if (acknowledged != null && !acknowledged.equals(row.messageId)) return;
        if (pending.clientMessageId.equals(row.clientMessageId)
                || row.clientMessageId == null && row.messageId.equals(acknowledged)) clearPending();
    }

    private void clearPending() { pending = null; acknowledged = null; }

    @Override public void close() {
        if (closed) return;
        closed = true;
        clearPending();
        selected = null;
        visible.clear();
        removed.clear();
        reactions.clear();
        Runnable invalidate = redraw;
        redraw = () -> {};
        invalidate.run();
    }
}
