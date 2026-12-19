package com.nexa.chat.feature.home;

import com.nexa.chat.feature.messaging.v4.MessagingContract;
import java.time.Duration;
import java.time.Instant;

/** Presentation deadlines may restrict actions. Only the server can admit a request or a chat. */
final class RequestPolicy {
    enum State { PENDING, ACCEPTED, DECLINED, EXPIRED }
    private static final Duration LIFETIME = Duration.ofDays(30);
    private static final Duration COOLDOWN = Duration.ofDays(7);

    static State state(MessagingContract.Status status, Instant sent, Instant now) {
        if (status == MessagingContract.Status.ACCEPTED) return State.ACCEPTED;
        if (status == MessagingContract.Status.REJECTED) return State.DECLINED;
        return Duration.between(sent, now).compareTo(LIFETIME) >= 0 ? State.EXPIRED : State.PENDING;
    }

    static boolean mayIntroduce(boolean admitted, boolean pendingEitherWay, Instant declined, Instant now) {
        return admitted && !pendingEitherWay && (declined == null
                || Duration.between(declined, now).compareTo(COOLDOWN) >= 0);
    }

    // A declined row without an authoritative decision time must not enable resend.
    static boolean mayResend(State state, boolean permitted, boolean pending, Instant declined, Instant now) {
        if (state == State.EXPIRED) return mayIntroduce(permitted, pending, null, now);
        return state == State.DECLINED && declined != null && !declined.isAfter(now)
                && mayIntroduce(permitted, pending, declined, now);
    }

    static boolean hasText(CharSequence value) {
        if (value == null) return false;
        for (int i = 0; i < value.length(); i++)
            if (!Character.isWhitespace(value.charAt(i)) && !Character.isSpaceChar(value.charAt(i))) return true;
        return false;
    }

    private RequestPolicy() {}
}
