package com.nexa.chat.feature.calling;

import java.util.Set;
import java.util.UUID;

/** Participant snapshot from admission. GROUP topology and subscription policy are deliberately absent. */
public interface CallSession extends AutoCloseable {
    UUID id();
    Set<UUID> participants();
    CallStateMachine.State state();
    boolean start();
    boolean accept();
    void hangup();
    boolean microphone(boolean enabled);
    boolean camera(boolean enabled);
    boolean switchCamera();
    @Override void close();
}
