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

    static boolean hasText(CharSequence value) {
        for (int i = 0; i < value.length(); i++)
            if (!Character.isWhitespace(value.charAt(i)) && !Character.isSpaceChar(value.charAt(i))) return true;
        return false;
    }

    private RequestPolicy() {}
}
