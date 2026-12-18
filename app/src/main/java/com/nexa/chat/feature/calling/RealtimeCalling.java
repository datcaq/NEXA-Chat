package com.nexa.chat.feature.calling;

import com.nexa.chat.feature.calling.IceCandidateQueue.Candidate;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

/** No codec is installed until TV3 defines capability, protocol and envelope validation. */
public final class RealtimeCalling implements AutoCloseable {
    public interface Contract {
        boolean authorized(CallAdmission admission, UUID generation, String echoedProtocol);
        String encode(UUID generation, CallAdmission admission, UUID operation,
                      CallSignalingPort.Kind kind, String sdp, Candidate ice);
        // Return false for non-call frames. Validate all identities before dispatch.
        boolean route(String frame, UUID generation, CallAdmission admission, CallSignalingDispatcher sink);
    }

    private final CallAdmission admission;
    private final UUID generation;
    private final Contract contract;
    private final BooleanSupplier current;
    private final Predicate<String> send;
    private final String protocol;
    private boolean retired;
    private final CallSignalingDispatcher dispatcher = new CallSignalingDispatcher(this::write);

    public RealtimeCalling(CallAdmission admission, UUID generation, String protocol, Contract contract,
                           BooleanSupplier current, Predicate<String> send) {
        this.admission = admission;
        this.generation = generation;
        this.protocol = protocol;
        this.contract = contract;
        this.current = current;
        this.send = send;
        if (!allowed()) throw new IllegalStateException("Calling disabled");
    }

    public CallSignalingDispatcher dispatcher() { return dispatcher; }

    private boolean allowed() {
        return !retired && protocol != null && !protocol.isEmpty() && generation != null
                && current.getAsBoolean() && admission.valid() && admission.direct()
                && contract != null && contract.authorized(admission, generation, protocol);
    }

    private boolean write(CallAdmission scope, UUID operation, CallSignalingPort.Kind kind,
                          String sdp, Candidate ice) {
        if (scope != admission || !allowed()) return false;
        String frame = contract.encode(generation, admission, operation, kind, sdp, ice);
        return frame != null && !frame.isEmpty() && allowed() && send.test(frame);
    }

    public boolean route(String frame) {
        try {
            if (allowed()) return contract.route(frame, generation, admission, dispatcher);
        } catch (RuntimeException invalid) {
            close();
            return true;
        }
        close();
        return false;
    }

    @Override public void close() {
        retired = true;
        dispatcher.close();
    }
}
