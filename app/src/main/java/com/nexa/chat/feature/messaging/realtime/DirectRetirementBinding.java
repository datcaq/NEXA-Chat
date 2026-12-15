package com.nexa.chat.feature.messaging.realtime;

import com.google.gson.JsonObject;
import java.util.ArrayDeque;
import java.util.UUID;
import java.util.function.Predicate;

/** Serial socket callbacks. Retirement may race the HTTP 201 response. */
final class DirectRetirementBinding {
    private final DirectChatScope.Admission admission;
    private final UUID generation, thread;
    private final Runnable cleanup;
    private final ArrayDeque<JsonObject> early = new ArrayDeque<>();
    private Predicate<JsonObject> matches;

    DirectRetirementBinding(DirectChatScope.Admission admission, UUID generation, UUID thread, Runnable cleanup) {
        this.admission = admission;
        this.generation = generation;
        this.thread = thread;
        this.cleanup = cleanup;
    }

    boolean bind(UUID subscription) {
        if (!admission.accepts() || matches != null) return false;
        matches = admission.observeRetirement(generation, subscription);
        while (!early.isEmpty()) if (receive(early.removeFirst())) return false;
        return admission.accepts();
    }

    boolean receive(JsonObject event) {
        if (!admission.accepts() || !generation.equals(GroupChatWire.uuid(event, "connectionGeneration"))
                || !thread.equals(GroupChatWire.uuid(event, "conversationId"))) return false;
        if (matches == null) {
            if (early.size() >= 64) throw new IllegalArgumentException("Retirement queue full");
            early.addLast(event.deepCopy());
            return false;
        }
        if (!matches.test(event)) return false;
        cleanup.run();
        return true;
    }
}
