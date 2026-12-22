package com.nexa.chat.feature.calling;

import java.util.function.Consumer;

/** One peer per DIRECT admission. Marshal callbacks to the owning serial dispatcher. */
public interface PeerConnectionOwner extends AutoCloseable {
    interface Listener {
        void candidate(IceCandidateQueue.Candidate ice);
        void connected();
        void disconnected();
        void failed();
        default void transportFailed() { failed(); }
        default void mediaChanged() {}
    }
    void start(CallAdmission admission, Listener listener);
    // Complete after setLocalDescription succeeds, and after gathering when non-trickle.
    void local(boolean offer, Consumer<String> committed);
    void remote(boolean offer, String sdp, Runnable committed);
    void add(IceCandidateQueue.Candidate ice);
    @Override void close();
}
