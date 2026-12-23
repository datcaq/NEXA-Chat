package com.nexa.chat.feature.groupshost;

import com.nexa.chat.feature.groups.GroupsAccountScope;
import com.nexa.chat.feature.messaging.realtime.GroupHostAdapter;
import com.nexa.chat.feature.messaging.realtime.GroupPresentation;

import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** One screen on the UI thread. The host never creates or retains membership facts. */
final class GroupHostSession implements AutoCloseable {
    interface Screen extends GroupPresentation.View {
        default boolean acceptsPeriod(UUID actual) { return true; }
        void checking();
        void denied();
    }

    private final GroupsAccountScope scope;
    private final UUID group;
    private final BooleanSupplier current;
    private final java.util.function.Function<UUID, GroupHostAdapter> adapters;
    private Screen screen;
    private GroupHostAdapter adapter;
    private GroupPresentation.Binding binding;
    private long generation;
    private final GroupSendTracker sends = new GroupSendTracker();

    static UUID parseId(String id) {
        if (id == null || id.length() != 36) return null;
        try {
            UUID parsed = UUID.fromString(id);
            return parsed.toString().equals(id) ? parsed : null;
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    GroupHostSession(GroupsAccountScope scope, UUID group, BooleanSupplier current, Screen screen) {
        this(scope, group, current, screen, id -> GroupHostAdapter.create(scope, id));
    }

    GroupHostSession(GroupsAccountScope scope, UUID group, BooleanSupplier current, Screen screen,
                     java.util.function.Function<UUID, GroupHostAdapter> adapters) {
        this.adapters = adapters;
        this.scope = scope;
        this.group = group;
        this.current = current;
        this.screen = screen;
    }

    enum Event { OPEN, FOREGROUND, RECONNECT }

    void request(Event event) {
        if (screen == null) return;
        suspend();
        if (!active()) return;
        screen.checking();
        if (!active()) return;
        adapter = adapters.apply(group);
        if (adapter == null) {
            screen.denied();
            return;
        }
        var result = callback();
        switch (event) {
            case OPEN: adapter.open(result); break;
            case FOREGROUND: adapter.foreground(result); break;
            case RECONNECT: adapter.reconnect(result); break;
        }
    }

    private boolean active() {
        return screen != null && current.getAsBoolean() && scope.hasAccess();
    }

    Consumer<Optional<GroupPresentation>> callback() {
        long ticket = ++generation;
        return result -> {
            if (ticket != generation || !active()) {
                result.ifPresent(GroupPresentation::invalidate);
                return;
            }
            generation++; // Consume this result before any synchronous view callback.
            long admitted = generation;
            if (!result.isPresent()) {
                screen.denied();
                return;
            }
            if (!screen.acceptsPeriod(period().orElse(null))) {
                result.get().invalidate();
                screen.denied();
                return;
            }
            var next = result.get().attach(screen);
            if (admitted == generation && active()) binding = next;
            else {
                next.detach();
                result.get().invalidate();
            }
        };
    }

    // During attach() the first replace arrives before the Binding is returned.
    Optional<UUID> period() {
        var owner = adapter;
        return owner == null ? Optional.empty() : owner.verifiedMembershipPeriod();
    }

    boolean sending() { return sends.busy(); }

    boolean send(String text, Consumer<GroupHostAdapter.SendStatus> render) {
        if (!active() || binding == null || adapter == null) return false;
        var owner = adapter;
        long ticket = generation;
        var lineage = period();
        if (!lineage.isPresent() || adapter != owner) return false;
        return sends.submit(owner::observeSends, () -> owner.sendText(text), status -> {
            if (ticket != generation || adapter != owner || !active()) return;
            // TV2 clears its link before reporting failure/retirement. Only a live
            // period may publish a positive status into this presentation.
            if ((status == GroupHostAdapter.SendStatus.PERSISTED_ACK
                    || status == GroupHostAdapter.SendStatus.DISPATCHED_UNCONFIRMED)
                    && !lineage.equals(period())) return;
            render.accept(status);
        });
    }

    void redraw() {
        if (!active()) suspend();
        else if (binding != null) binding.redraw();
    }

    void suspend() {
        generation++;
        sends.close();
        var old = binding;
        binding = null;
        var previous = adapter;
        adapter = null;
        if (old != null) old.detach();
        if (previous != null) previous.invalidate();
        if (screen != null) screen.clear();
    }

    @Override public void close() {
        suspend();
        screen = null;
    }
}
