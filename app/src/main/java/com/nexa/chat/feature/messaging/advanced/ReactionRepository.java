package com.nexa.chat.feature.messaging.advanced;

import java.util.*;
import java.math.BigInteger;
import java.util.function.Predicate;

/** Normalized authorized aggregates for both HISTORY and LIVE. No actor roster or HTTP schema. */
public final class ReactionRepository {
    public interface Port {
        boolean change(ChatAdmission admission, UUID operationId, UUID message, String emoji, long expectedRevision);
    }

    public static final class Aggregate {
        private final ChatAdmission owner;
        public final UUID messageId;
        public final long revision;
        public final Map<String, BigInteger> counts;
        public final String mine;

        private Aggregate(ChatAdmission owner, UUID messageId, long revision, Map<String, BigInteger> counts, String mine) {
            this.owner = owner;
            this.messageId = Objects.requireNonNull(messageId);
            this.revision = revision;
            this.counts = Collections.unmodifiableMap(counts);
            this.mine = mine;
        }
    }

    private final ChatAdmission scope;
    private final Predicate<UUID> visible;
    private final Port port;
    private final Set<String> allowed;
    private final Runnable redraw;
    private final Map<UUID, Aggregate> rows = new HashMap<>();
    private final Set<UUID> events = new HashSet<>();
    private final Map<UUID, UUID> pending = new HashMap<>();

    ReactionRepository(ChatAdmission scope, Predicate<UUID> visible, Port port,
            Collection<String> confirmedEmoji, Runnable redraw) {
        this.scope = scope;
        this.visible = visible;
        this.port = port;
        allowed = new LinkedHashSet<>(confirmedEmoji);
        this.redraw = redraw;
    }

    /** Decode only normalized scalar fields supplied by a negotiated adapter. */
    public Aggregate decode(UUID message, String revision, Map<String, String> counts, String mine) {
        if (revision == null || !revision.matches("0|[1-9][0-9]{0,18}")) throw new IllegalArgumentException();
        Map<String, BigInteger> result = new LinkedHashMap<>();
        for (var item : counts.entrySet()) {
            if (!allowed.contains(item.getKey()) || !item.getValue().matches("[1-9][0-9]*"))
                throw new IllegalArgumentException();
            result.put(item.getKey(), new BigInteger(item.getValue()));
        }
        if (mine != null && !result.containsKey(mine)) throw new IllegalArgumentException();
        return new Aggregate(scope, message, Long.parseLong(revision), result, mine);
    }

    public boolean merge(ChatAdmission owner, UUID eventId, Aggregate update) {
        if (owner != scope || update.owner != scope || port == null || !visible.test(update.messageId)
                || !allowed.containsAll(update.counts.keySet())) return false;
        Aggregate previous = rows.get(update.messageId);
        if (eventId != null && !events.add(eventId)) return false;
        if (previous != null && previous.revision >= update.revision) return false;
        rows.put(update.messageId, update);
        pending.remove(update.messageId);
        redraw.run();
        return true;
    }

    /** Serialized authorized reads may change peer counts at the same actor revision. */
    public boolean refresh(ChatAdmission owner, Aggregate update) {
        if (owner != scope || update.owner != scope || !visible.test(update.messageId)
                || port == null || !allowed.containsAll(update.counts.keySet())) return false;
        Aggregate previous = rows.get(update.messageId);
        if (previous == null || previous.revision != update.revision) return merge(owner, null, update);
        if (!Objects.equals(previous.mine, update.mine) || previous.counts.equals(update.counts)) return false;
        rows.put(update.messageId, update);
        redraw.run();
        return true;
    }

    public Aggregate get(UUID message) { return visible.test(message) ? rows.get(message) : null; }

    public Set<String> choices(UUID message) {
        return get(message) == null || pending.containsKey(message)
                ? Collections.emptySet() : Collections.unmodifiableSet(allowed);
    }

    public boolean toggle(UUID id, String emoji) {
        if (!choices(id).contains(emoji)) return false;
        Aggregate current = rows.get(id);
        UUID operation = UUID.randomUUID();
        pending.put(id, operation);
        if (port.change(scope, operation, id, emoji.equals(current.mine) ? null : emoji, current.revision))
            return true;
        pending.remove(id, operation);
        return false;
    }

    public void rejected(ChatAdmission owner, UUID id, UUID operation) {
        if (owner == scope && visible.test(id) && pending.remove(id, operation)) redraw.run();
    }

    void remove(UUID id) { rows.remove(id); pending.remove(id); }
    void clear() { rows.clear(); events.clear(); pending.clear(); }
}
