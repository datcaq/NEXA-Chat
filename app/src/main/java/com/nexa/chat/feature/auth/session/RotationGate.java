package com.nexa.chat.feature.auth.session;

/** One exchange per local generation. Never retry a possibly consumed token. */
final class RotationGate {
    enum State { IDLE, RESTORING, RETRY, UNCERTAIN }
    volatile State state = State.IDLE;
    private long generation;

    synchronized long begin() {
        if (state == State.RESTORING || state == State.UNCERTAIN) return -1;
        state = State.RESTORING;
        return ++generation;
    }

    synchronized boolean current(long id) {
        return generation == id && state == State.RESTORING;
    }

    synchronized boolean finish(long id, State next) {
        if (!current(id)) return false;
        state = next;
        return true;
    }

    synchronized void retire() {
        generation++;
        state = State.IDLE;
    }

    static State failure(boolean sent, boolean replaced) {
        return sent && !replaced ? State.UNCERTAIN : State.RETRY;
    }
}
