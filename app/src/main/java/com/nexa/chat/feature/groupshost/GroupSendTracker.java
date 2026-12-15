package com.nexa.chat.feature.groupshost;

import com.nexa.chat.feature.messaging.realtime.GroupHostAdapter.SendObserver;
import com.nexa.chat.feature.messaging.realtime.GroupHostAdapter.SendStatus;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;

/** One UI-thread submission per registration. TV2 allocates the ID inside sendText. */
final class GroupSendTracker {
    private Attempt current;

    private static final class Attempt {
        UUID id;
        Runnable detach;
    }

    boolean busy() { return current != null; }

    boolean submit(Function<SendObserver, Runnable> register, BooleanSupplier dispatch,
                   Consumer<SendStatus> render) {
        if (busy()) return false;
        Attempt attempt = new Attempt();
        current = attempt;
        try {
            attempt.detach = register.apply((id, status) -> {
                if (current != attempt || id == null || status == null) return;
                if (attempt.id != null && !attempt.id.equals(id)) return;
                attempt.id = id;
                if (status != SendStatus.DISPATCHED_UNCONFIRMED) close();
                render.accept(status);
            });
            boolean queued = dispatch.getAsBoolean();
            // A synchronous terminal event already consumed the attempt. Never overwrite it.
            if (current == attempt && !queued) {
                close();
                render.accept(SendStatus.LOCAL_REJECTED);
            }
            return queued;
        } catch (RuntimeException failure) {
            if (current == attempt) close();
            throw failure;
        }
    }

    void close() {
        Attempt old = current;
        current = null;
        if (old != null && old.detach != null) old.detach.run();
    }
}
