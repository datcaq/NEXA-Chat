package com.nexa.chat.feature.auth.session;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

import org.junit.Test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Queue;
import java.util.UUID;

public class LocalSessionRepositoryTest {
    @Test
    public void restoreWithoutVerificationStaysClosedAndRepeatedRequestsCoalesce() {
        LocalSessionRepository sessions = new LocalSessionRepository();
        SessionSnapshot initial = sessions.currentSnapshot();
        assertEquals(SessionRepository.State.CHECKING, initial.getState());
        assertNotEquals(initial.getSessionEpoch(),
                new LocalSessionRepository().currentSnapshot().getSessionEpoch());
        sessions.restore(initial.getSessionEpoch());
        SessionSnapshot unavailable = sessions.currentSnapshot();
        assertEquals(SessionRepository.State.UNAVAILABLE, unavailable.getState());
        assertNull(unavailable.getCurrentUserId());
        assertEquals(initial.getSessionEpoch(), unavailable.getSessionEpoch());

        sessions.restore(initial.getSessionEpoch());
        sessions.refresh(initial.getSessionEpoch());
        assertSame(unavailable, sessions.currentSnapshot());
    }

    @Test
    public void logoutInvalidatesImmediatelyAndStaleWorkCannotChangeReplacementEpoch() {
        LocalSessionRepository sessions = new LocalSessionRepository();
        UUID oldEpoch = sessions.currentSnapshot().getSessionEpoch();
        sessions.logout(oldEpoch);
        SessionSnapshot signedOut = sessions.currentSnapshot();
        assertEquals(SessionRepository.State.SIGNED_OUT, signedOut.getState());
        assertNull(signedOut.getCurrentUserId());
        assertNotEquals(oldEpoch, signedOut.getSessionEpoch());

        sessions.restore(oldEpoch);
        sessions.refresh(oldEpoch);
        sessions.logout(oldEpoch);
        sessions.restore(signedOut.getSessionEpoch());
        assertSame(signedOut, sessions.currentSnapshot());
    }

    @Test
    public void oneQueuedDrainDeliversSnapshotsInPublicationOrder() {
        LocalSessionRepository sessions = new LocalSessionRepository();
        Queue<Runnable> executor = new ArrayDeque<>();
        List<SessionRepository.State> states = new ArrayList<>();
        UUID epoch = sessions.currentSnapshot().getSessionEpoch();
        try (SessionRepository.Subscription ignored = sessions.observe(executor::add,
                value -> states.add(value.getState()))) {
            sessions.refresh(epoch);
            sessions.logout(epoch);
            assertEquals(1, executor.size());
            assertEquals(SessionRepository.State.SIGNED_OUT, sessions.currentSnapshot().getState());
            executor.remove().run();
            assertEquals(Arrays.asList(SessionRepository.State.CHECKING,
                    SessionRepository.State.UNAVAILABLE, SessionRepository.State.SIGNED_OUT), states);
        }
    }

    @Test
    public void closeSuppressesQueuedDeliveryAndIsIdempotent() {
        LocalSessionRepository sessions = new LocalSessionRepository();
        Queue<Runnable> executor = new ArrayDeque<>();
        List<SessionSnapshot> delivered = new ArrayList<>();
        SessionRepository.Subscription subscription = sessions.observe(executor::add, delivered::add);
        subscription.close();
        subscription.close();
        sessions.logout(sessions.currentSnapshot().getSessionEpoch());
        executor.remove().run();
        assertEquals(0, delivered.size());
    }
}
