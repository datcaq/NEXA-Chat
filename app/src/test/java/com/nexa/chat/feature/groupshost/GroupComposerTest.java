package com.nexa.chat.feature.groupshost;

import static org.junit.Assert.*;
import org.junit.Test;

public class GroupComposerTest {
    private final GroupComposer model = new GroupComposer();

    @Test public void unresolvedReadOnlyAndDefaultDenyNeverDispatch() {
        assertFalse(model.submit("x", s -> { throw new AssertionError(); }));
        model.update(false, true, 0);
        assertFalse(model.visible());
        model.update(true, false, 0);
        assertFalse(model.visible());
    }

    @Test public void pendingAndReentrantTapsAreRejected() {
        model.update(true, true, 0);
        assertTrue(model.submit("x", s -> {
            assertFalse(model.submit(s, t -> true));
            model.update(true, true, 1);
            return true;
        }));
        assertFalse(model.submit("x", s -> true));
        model.update(true, true, 0);
        assertFalse(model.busy());
    }

    @Test public void invalidAndRejectedSendNeverReportSuccess() {
        model.update(true, true, 0);
        assertFalse(model.submit("  ", s -> true));
        assertFalse(model.submit("a\0", s -> true));
        assertFalse(model.submit("x", s -> false));
        assertFalse(model.busy());
    }

    @Test public void revocationWhilePendingCannotResubmit() {
        model.update(true, true, 1);
        model.clear();
        assertFalse(model.submit("x", s -> true));
    }
}
