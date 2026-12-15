package com.nexa.chat.feature.groupshost;

import java.util.function.Predicate;

/** UI-thread gate. Only the current presentation supplies capability and pending state. */
final class GroupComposer {
    private boolean writable, dispatching, pending;

    void update(boolean history, boolean messaging, int count) {
        writable = history && messaging;
        pending = count != 0;
    }

    boolean visible() { return writable; }
    boolean busy() { return pending || dispatching; }

    boolean submit(String text, Predicate<String> dispatch) {
        if (!writable || busy() || text == null || text.indexOf(0) >= 0
                || text.codePoints().allMatch(Character::isWhitespace)) return false;
        dispatching = true;
        try {
            return dispatch.test(text);
        } finally {
            dispatching = false;
        }
    }

    void clear() { writable = pending = false; }
}
