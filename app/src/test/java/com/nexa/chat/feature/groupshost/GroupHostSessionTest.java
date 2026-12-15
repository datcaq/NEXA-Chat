package com.nexa.chat.feature.groupshost;

import static org.junit.Assert.*;

import com.nexa.chat.feature.groups.GroupsAccountScope;
import com.nexa.chat.feature.messaging.realtime.GroupChatWire;
import com.nexa.chat.feature.messaging.realtime.GroupPresentation;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.After;
import org.junit.Test;

public class GroupHostSessionTest {
    private final UUID id = UUID.randomUUID();
    private boolean current = true;
    private final GroupsAccountScope account = new GroupsAccountScope(UUID.randomUUID(),
            UUID.randomUUID(), () -> GroupsAccountScope.Access.ACTIVE, Runnable::run);
    private final Screen view = new Screen();
    private final GroupHostSession host = new GroupHostSession(account, id, () -> current, view);

    private static final class Screen implements GroupHostSession.Screen {
        int denied, checks, paints, pending;
        public void checking() { checks++; }
        public void denied() { denied++; }
        public void clear() { pending = 0; }
        public void replace(List<GroupChatWire.Message> rows, boolean history, boolean send, int n) {
            paints++;
            pending = n;
        }
    }

    // Presentation spy only. No membership, resolver, transport or messages.
    private static final class Probe implements GroupPresentation {
        int attachments, detached, invalidated;
        public Binding attach(View view) {
            attachments++;
            return new Binding() {
                public void redraw() { view.replace(List.of(), false, false, 1); }
                public void detach() { detached++; view.clear(); }
            };
        }
        public void invalidate() { invalidated++; }
    }

    @After public void cleanup() { host.close(); account.close(); }

    @Test public void navigationUsesOnlyExactCanonicalId() {
        assertEquals(id, GroupHostSession.parseId(id.toString()));
        for (String bad : new String[] {null, "", "1-2-3-4-5", " " + id, "group-1",
                "AAAAAAAA-AAAA-AAAA-AAAA-AAAAAAAAAAAA"})
            assertNull(GroupHostSession.parseId(bad));
    }

    @Test public void realFactoryDeniesOpenForegroundAndReconnect() {
        for (var event : GroupHostSession.Event.values()) host.request(event);
        assertEquals(3, view.checks);
        assertEquals(3, view.denied);
        assertEquals(0, view.paints);
    }

    @Test public void dismissAndFinishDetachOnlyOnceAndRejectQueuedRedraw() {
        var probe = new Probe();
        host.callback().accept(Optional.of(probe));
        host.redraw();
        assertEquals(1, view.pending);
        Runnable delayed = host::redraw;
        host.close();
        host.close();
        delayed.run();
        assertEquals(1, probe.detached);
        assertEquals(0, view.pending);
        assertEquals(1, view.paints);
    }

    @Test public void rotationNeverTransfersPendingAdmission() {
        var late = host.callback();
        host.close();
        var next = new Screen();
        try (var replacement = new GroupHostSession(account, id, () -> true, next)) {
            replacement.request(GroupHostSession.Event.OPEN);
            var probe = new Probe();
            late.accept(Optional.of(probe));
            assertEquals(0, probe.attachments);
            assertEquals(1, probe.invalidated);
            assertEquals(1, next.denied);
        }
    }

    @Test public void logoutWhilePendingNeverAttaches() {
        var late = host.callback();
        account.close();
        var probe = new Probe();
        late.accept(Optional.of(probe));
        assertEquals(1, probe.invalidated);
        assertEquals(0, probe.attachments);
    }

    @Test public void replacedAccountCannotReceiveOldRedrawOrAdmission() {
        var probe = new Probe();
        host.callback().accept(Optional.of(probe));
        host.redraw();
        current = false;
        host.redraw();
        assertEquals(0, view.pending);
        assertEquals(1, view.paints);
        host.request(GroupHostSession.Event.FOREGROUND);
        assertEquals(0, view.checks);
    }

    @Test public void foregroundAndReconnectDiscardEarlierRequestAndClearUi() {
        var probe = new Probe();
        host.callback().accept(Optional.of(probe));
        host.redraw();
        host.suspend();
        assertEquals(0, view.pending);
        var stale = host.callback();
        host.request(GroupHostSession.Event.FOREGROUND);
        host.request(GroupHostSession.Event.RECONNECT);
        stale.accept(Optional.of(probe));
        assertEquals(1, probe.attachments);
        assertEquals(1, probe.invalidated);
        assertEquals(2, view.denied);
    }

    @Test public void dismissDoesNotCloseSharedAccountOrRetireOtherConsumers() {
        host.request(GroupHostSession.Event.OPEN);
        host.close();
        assertTrue(account.hasAccess());
        assertTrue(account.runIfCurrent(() -> {}));
    }

    @Test public void exclusiveOwnerIsCheckedAgainOnResumeAndReconnect() {
        int[] calls = {0};
        boolean[] occupied = {true};
        try (var scoped = new GroupHostSession(account, id, () -> current, view, requested -> {
            assertEquals(id, requested);
            calls[0]++;
            if (occupied[0]) return null;
            return com.nexa.chat.feature.messaging.realtime.GroupHostAdapter.create(account, requested);
        })) {
            scoped.request(GroupHostSession.Event.OPEN);
            occupied[0] = false;
            scoped.request(GroupHostSession.Event.FOREGROUND);
            scoped.request(GroupHostSession.Event.RECONNECT);
            assertEquals(3, calls[0]);
            assertEquals(3, view.denied);
            assertEquals(0, view.paints);
            current = false;
            scoped.request(GroupHostSession.Event.RECONNECT);
            assertEquals(3, calls[0]);
        }
    }
}
