package com.nexa.chat.feature.calling;

public interface AudioDeviceController {
    boolean microphone(boolean enabled);
    // Optional device controls. A peer that only owns capture never advertises routing.
    default boolean canRoute() { return false; }
    default boolean speakerOn() { return false; }
    default boolean routeSpeaker(boolean enabled) { return false; }
    default void releaseRoute() {}
}
