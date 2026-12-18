package com.nexa.chat.feature.calling;

import java.util.UUID;

/** One typed dispatch point per existing authenticated /realtime owner. No socket or wire codec. */
public final class CallSignalingDispatcher implements CallSignalingPort, AutoCloseable {
    private final CallSignalingPort writer;
    private DirectCall call;
    private boolean closed;
    private final java.util.Set<UUID> admitted = new java.util.HashSet<>();

    public CallSignalingDispatcher(CallSignalingPort negotiatedWriter) {
        writer = java.util.Objects.requireNonNull(negotiatedWriter);
    }

    boolean bind(DirectCall next) {
        if (closed || writer == OFF || !next.scope.valid() || call != null && !call.terminal()
                || admitted.size() >= 1024 || !admitted.add(next.id())) return false;
        call = next;
        return true;
    }

    @Override public boolean send(CallAdmission admission, UUID operation, Kind kind,
                                  String sdp, IceCandidateQueue.Candidate candidate) {
        return call != null && call.scope == admission && admission.valid()
                && writer.send(admission, operation, kind, sdp, candidate);
    }

    /** The host supplies the exact local admission resolved after verification, never peer input. */
    public boolean receive(CallAdmission admission, UUID sender, UUID event, long sequence,
                           Kind kind, String sdp, IceCandidateQueue.Candidate ice) {
        if (call == null || call.scope != admission || sender == null
                || !admission.participants.contains(sender) || sender.equals(admission.chat.session.account())
                || event == null || sequence < 0 || kind == null) return false;
        return call.receive(event, sequence, kind, sdp, ice);
    }

    @Override public void close() {
        closed = true;
        admitted.clear();
        if (call != null) call.close();
        call = null;
    }
}
