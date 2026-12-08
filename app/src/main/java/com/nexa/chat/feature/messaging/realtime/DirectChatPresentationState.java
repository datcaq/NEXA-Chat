package com.nexa.chat.feature.messaging.realtime;

import java.util.function.BooleanSupplier;

/** Main-thread state and ownership of a single DIRECT dialog presentation. */
final class DirectChatPresentationState {
    private final BooleanSupplier current;
    private Runnable binding;
    private String draft = "";
    private boolean started;

    DirectChatPresentationState(BooleanSupplier current) { this.current = current; }

    boolean attach(Runnable replacement) {
        if (!current.getAsBoolean()) return false;
        detach();
        if (!current.getAsBoolean()) return false;
        binding = replacement;
        return true;
    }

    void release(Runnable retiring) {
        if (binding == retiring) binding = null;
    }

    boolean accepts(Runnable candidate) {
        return candidate != null && candidate == binding && current.getAsBoolean();
    }

    void detach() {
        Runnable retiring = binding;
        binding = null;
        if (retiring != null) retiring.run();
    }

    void startOnce(Runnable connect) {
        if (!started && current.getAsBoolean()) {
            started = true;
            connect.run();
        }
    }

    String draft() { return current.getAsBoolean() ? draft : ""; }

    void edit(String text) {
        if (current.getAsBoolean()) draft = text;
    }

    void clear() {
        draft = "";
        detach();
    }
}
