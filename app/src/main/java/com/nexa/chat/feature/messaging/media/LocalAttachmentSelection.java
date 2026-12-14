package com.nexa.chat.feature.messaging.media;

import java.util.function.BooleanSupplier;

/** Main-thread selection state. Only an explicit picker result starts preparation. */
final class LocalAttachmentSelection<T> {
    enum Status { CANCELLED, PREPARING, SELECTED, FAILED }

    private final BooleanSupplier scope;
    private long generation;
    private Status status = Status.CANCELLED;
    private T selected;
    private boolean closed;

    LocalAttachmentSelection(BooleanSupplier scope) { this.scope = scope; }

    boolean active() { return !closed && scope.getAsBoolean(); }

    long begin() {
        if (!active()) return -1;
        selected = null;
        status = Status.PREPARING;
        return ++generation;
    }

    boolean finish(long request, T result) {
        if (!active() || request != generation || status != Status.PREPARING) return false;
        selected = result;
        status = result == null ? Status.FAILED : Status.SELECTED;
        return true;
    }

    void cancel() {
        ++generation;
        selected = null;
        status = Status.CANCELLED;
    }

    void close() {
        closed = true;
        cancel();
    }

    Status status() { return active() ? status : Status.CANCELLED; }
    T selected() { return active() ? selected : null; }
}
