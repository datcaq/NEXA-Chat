package com.nexa.chat.feature.calling;

import java.util.UUID;

/** Typed commands only. A negotiated dispatcher must supply authenticated identity and generation. */
public interface CallSignalingPort {
    enum Kind { INVITE, ACCEPT, REJECT, CANCEL, HANGUP, JOIN, LEAVE, BUSY, OFFER, ANSWER, ICE }
    boolean send(CallAdmission admission, UUID operation, Kind kind, String sdp, IceCandidateQueue.Candidate ice);
    CallSignalingPort OFF = (a, op, kind, sdp, ice) -> false;
}
