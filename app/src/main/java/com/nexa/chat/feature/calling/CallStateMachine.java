package com.nexa.chat.feature.calling;

public final class CallStateMachine {
    public enum State { IDLE, OUTGOING, INCOMING, CONNECTING, CONNECTED, RECONNECTING, ENDED, FAILED }
    private State state = State.IDLE;

    public State state() { return state; }
    public boolean terminal() { return state == State.ENDED || state == State.FAILED; }

    boolean move(State next) {
        if (terminal() || state == next) return false;
        boolean allowed = next == State.ENDED || next == State.FAILED;
        switch (state) {
            case IDLE: allowed |= next == State.OUTGOING || next == State.INCOMING; break;
            case OUTGOING:
            case INCOMING: allowed |= next == State.CONNECTING; break;
            case CONNECTING: allowed |= next == State.CONNECTED || next == State.RECONNECTING; break;
            case CONNECTED: allowed |= next == State.RECONNECTING; break;
            case RECONNECTING: allowed |= next == State.CONNECTED; break;
            default: return false;
        }
        if (allowed) state = next;
        return allowed;
    }
}
