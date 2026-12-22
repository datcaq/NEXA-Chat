package com.nexa.chat.feature.calling;

import java.util.UUID;

/** One typed dispatch point per existing authenticated /realtime owner. No socket or wire codec. */
public final class CallSignalingDispatcher implements CallSignalingPort, AutoCloseable {
    private final CallSignalingPort writer;
    private DirectCall call;
    private final java.util.Set<UUID> operations = new java.util.HashSet<>();

    /** PROPOSED decoded DIRECT envelope. Sender and generation come from the verified channel. */
    public static final class Signal {
        final UUID callId, conversationId, authorityId, operationId, eventId;
        final long revision;
        final Kind type;
        final String sdp;
        final IceCandidateQueue.Candidate ice;

        public Signal(UUID callId, UUID conversationId, UUID authorityId, UUID operationId, UUID eventId,
                      long revision, Kind type, String sdp, IceCandidateQueue.Candidate ice) {
            this.callId = callId;
            this.conversationId = conversationId;
            this.authorityId = authorityId;
            this.operationId = operationId;
            this.eventId = eventId;
            this.revision = revision;
            this.type = type;
            this.sdp = sdp;
            this.ice = ice;
        }
    }

    public boolean receive(CallAdmission generation, UUID sender, Signal signal) {
        if (closed || call == null || generation == null || generation != call.scope
                || !generation.valid() || !generation.direct() || signal == null
                || !generation.id.equals(signal.callId)
                || !generation.chat.conversation.equals(signal.conversationId)
                || !generation.chat.lineage.equals(signal.authorityId)
                || signal.operationId == null || !operations.add(signal.operationId)) return false;
        if (receive(generation, sender, signal.eventId, signal.revision, signal.type, signal.sdp, signal.ice))
            return true;
        operations.remove(signal.operationId);
        return false;
    }
    private boolean closed;
    private final java.util.Set<UUID> admitted = new java.util.HashSet<>();

    public CallSignalingDispatcher(CallSignalingPort negotiatedWriter) {
        writer = java.util.Objects.requireNonNull(negotiatedWriter);
    }

    public boolean busy(){ return !closed && call!=null && call.active(); }
    boolean serverBusy(CallAdmission owner) {
        return !closed && call != null && call.scope == owner && call.serverBusy();
    }

    boolean finished(){ return closed || call==null || call.terminal(); }
    void disconnected(CallAdmission owner){
        if(!finished() && call.scope==owner) call.disconnected();
    }

    boolean bind(DirectCall next) {
        if (closed || writer == OFF || !next.scope.valid() || call != null && !call.terminal()
                || admitted.size() >= 1024 || !admitted.add(next.id())) return false;
        operations.clear();
        call = next;
        return true;
    }

    @Override public boolean send(CallAdmission admission, UUID operation, Kind kind,
                                  String sdp, IceCandidateQueue.Candidate candidate) {
        return !closed && call != null && call.scope == admission && admission.valid()
                && operation!=null && kind!=null && kind!=Kind.JOIN && kind!=Kind.LEAVE
                && (!call.terminal() || kind==Kind.CANCEL || kind==Kind.HANGUP || kind==Kind.REJECT)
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
        operations.clear();
        admitted.clear();
        if (call != null) call.close();
        call = null;
    }
}
