package com.nexa.chat.feature.messaging.v4;

import com.nexa.chat.feature.messaging.inbox.PremiumInboxState;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.*;
import java.util.*;
import java.util.function.*;

/** Read-only projection on the serialized Inbox owner. No transport or endpoint by default. */
public final class WorkSyncAdapter implements AutoCloseable {
    public interface Source {
        boolean enabled(Scope scope);
        Runnable subscribe(Scope scope, String inboxRevision, Consumer<Snapshot> receive);
    }

    public static final class Snapshot {
        final Scope owner;
        final String inboxRevision;
        final long revision;
        final List<UUID> conversations;
        public Snapshot(Scope owner, String inboxRevision, long revision, Collection<UUID> conversations) {
            this.owner = Objects.requireNonNull(owner);
            this.inboxRevision = Objects.requireNonNull(inboxRevision);
            this.revision = revision;
            this.conversations = Collections.unmodifiableList(new ArrayList<>(conversations));
        }
    }

    private final Scope owner;
    private final Supplier<Scope> live;
    private final WorkClassification projection;
    private final Runnable changed;
    private final Source source;
    private Runnable cancel = () -> {};
    private boolean closed, subscribed;

    public WorkSyncAdapter(Scope owner, Supplier<Scope> live, WorkClassification projection,
                           Source source, Runnable changed) {
        this.owner = owner;
        this.live = live;
        this.projection = projection;
        this.source = source;
        this.changed = changed;
    }

    private boolean enabled() {
        return !closed && source != null && owner.equals(live.get()) && source.enabled(owner);
    }

    public void bind(PremiumInboxState inbox) {
        if (!enabled() || !inbox.valid()) { invalidate(); return; }
        if (subscribed) return;
        Object ticket = projection.ticket();
        String revision = inbox.snapshotRevision();
        Map<UUID,Summary> rows = new HashMap<>();
        for (Summary row : inbox.rows(Filter.ALL)) {
            if (!inbox.owns(owner,row)) return;
            rows.put(row.conversationId(),row);
        }
        subscribed = true;
        Runnable stop = source.subscribe(owner,revision,snapshot -> {
            if (ticket != projection.ticket()) return;
            if (!enabled() || !inbox.valid() || !revision.equals(inbox.snapshotRevision())) {
                invalidate();
                changed.run();
                return;
            }
            if (!owner.equals(snapshot.owner) || !revision.equals(snapshot.inboxRevision)) return;
            List<Summary> matches = new ArrayList<>();
            for (UUID id : snapshot.conversations) {
                Summary row = rows.get(id);
                if (row == null || !inbox.owns(owner,row)) return;
                matches.add(row);
            }
            if (projection.replace(ticket,owner,snapshot.revision,inbox,matches)) changed.run();
        });
        if (ticket != projection.ticket()) stop.run();
        else cancel = stop;
    }

    public void invalidate() {
        subscribed = false;
        projection.invalidate();
        Runnable stop = cancel;
        cancel = () -> {};
        stop.run();
    }

    @Override public void close() { closed = true; invalidate(); }
}
