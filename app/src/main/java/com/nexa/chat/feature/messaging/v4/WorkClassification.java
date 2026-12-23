package com.nexa.chat.feature.messaging.v4;

import com.nexa.chat.feature.messaging.inbox.PremiumInboxState;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.*;
import java.util.*;
import java.util.function.Supplier;

/** Proposed snapshot only. No inference from titles, unread, GROUP or local selection. */
public final class WorkClassification implements AutoCloseable {
    private final Scope owner;
    private final Supplier<Scope> live;
    private final Set<Summary> work = Collections.newSetFromMap(new IdentityHashMap<>());
    private long revision = -1;
    private Object generation = new Object();
    private boolean closed, ready;

    public WorkClassification(Scope owner, Supplier<Scope> live) {
        this.owner = Objects.requireNonNull(owner);
        this.live = Objects.requireNonNull(live);
    }

    public Object ticket() { return generation; }

    public void invalidate() {
        generation = new Object();
        work.clear();
        ready = false;
    }

    private boolean current() {
        if (!closed && !owner.equals(live.get())) close();
        return !closed;
    }

    public boolean replace(Object ticket, Scope scope, long next, PremiumInboxState state, List<Summary> rows) {
        if (!current() || !owner.equals(scope) || generation != ticket || !state.valid()
                || next < 0 || next < revision || ready && next == revision) return false;
        Set<UUID> ids = new HashSet<>();
        for (Summary row : rows)
            if (row == null || !state.owns(owner,row) || !ids.add(row.conversationId())) return false;
        work.clear();
        work.addAll(rows);
        ready = true;
        revision = next;
        return true;
    }

    public boolean available() { return current() && ready; }
    public boolean contains(PremiumInboxState state, Summary row) {
        return available() && work.contains(row) && state.owns(owner,row);
    }
    @Override public void close() { closed = true; invalidate(); }
}
