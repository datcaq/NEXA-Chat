package com.nexa.chat.feature.auth.session;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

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
    public void admittedCallbackCanBeginAfterCloseAndQueuedLogoutIsDropped() throws Exception {
        CountDownLatch admitted = new CountDownLatch(1);
        CountDownLatch allowEntry = new CountDownLatch(1);
        LocalSessionRepository sessions = new LocalSessionRepository(() -> {
            admitted.countDown();
            await(allowEntry);
        });
        Queue<Runnable> executor = new ArrayDeque<>();
        List<SessionSnapshot> delivered = new ArrayList<>();
        SessionSnapshot initial = sessions.currentSnapshot();
        ExecutorService threads = Executors.newFixedThreadPool(2);
        try (SessionRepository.Subscription subscription = sessions.observe(executor::add,
                delivered::add)) {
            Future<?> drain = threads.submit(executor.remove());
            await(admitted);
            threads.submit(() -> {
                sessions.logout(initial.getSessionEpoch());
                subscription.close();
            }).get(10, TimeUnit.SECONDS);
            SessionSnapshot signedOut = sessions.currentSnapshot();
            assertEquals(SessionRepository.State.SIGNED_OUT, signedOut.getState());
            assertNotEquals(initial.getSessionEpoch(), signedOut.getSessionEpoch());

            allowEntry.countDown();
            drain.get(10, TimeUnit.SECONDS);
            assertEquals(Arrays.asList(initial), delivered);
            sessions.logout(delivered.get(0).getSessionEpoch());
            assertSame(signedOut, sessions.currentSnapshot());
        } finally {
            allowEntry.countDown();
            threads.shutdownNow();
        }
    }

    @Test
    public void observerCanCloseItsOwnSubscriptionAndDropRemainingQueue() {
        LocalSessionRepository sessions = new LocalSessionRepository();
        Queue<Runnable> executor = new ArrayDeque<>();
        List<SessionSnapshot> delivered = new ArrayList<>();
        AtomicReference<SessionRepository.Subscription> self = new AtomicReference<>();
        SessionSnapshot initial = sessions.currentSnapshot();
        self.set(sessions.observe(executor::add, value -> {
            delivered.add(value);
            self.get().close();
        }));
        sessions.refresh(initial.getSessionEpoch());
        executor.remove().run();
        assertEquals(Arrays.asList(initial), delivered);
    }

    @Test
    public void concurrentCloseAndLogoutCompleteWhileObserverIsInFlight() throws Exception {
        LocalSessionRepository sessions = new LocalSessionRepository();
        Queue<Runnable> executor = new ArrayDeque<>();
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch finish = new CountDownLatch(1);
        CyclicBarrier start = new CyclicBarrier(2);
        List<SessionSnapshot> delivered = new ArrayList<>();
        SessionSnapshot initial = sessions.currentSnapshot();
        ExecutorService threads = Executors.newFixedThreadPool(3);
        try (SessionRepository.Subscription subscription = sessions.observe(executor::add,
                value -> {
                    entered.countDown();
                    await(finish);
                    delivered.add(value);
                })) {
            Future<?> drain = threads.submit(executor.remove());
            await(entered);
            Future<?> close = threads.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                subscription.close();
                return null;
            });
            Future<?> logout = threads.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                sessions.logout(initial.getSessionEpoch());
                return null;
            });
            close.get(10, TimeUnit.SECONDS);
            logout.get(10, TimeUnit.SECONDS);
            assertEquals(SessionRepository.State.SIGNED_OUT, sessions.currentSnapshot().getState());
            assertNotEquals(initial.getSessionEpoch(), sessions.currentSnapshot().getSessionEpoch());

            finish.countDown();
            drain.get(10, TimeUnit.SECONDS);
            assertEquals(Arrays.asList(initial), delivered);
        } finally {
            finish.countDown();
            threads.shutdownNow();
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            assertTrue("Timed out waiting for test synchronization", latch.await(20, TimeUnit.SECONDS));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AssertionError(interrupted);
        }
    }

    @Test
    public void verifiedResultFromRetiredLoginCannotReplaceAnotherAccount() {
        LocalSessionRepository sessions = new LocalSessionRepository();
        UUID accountA = UUID.randomUUID();
        UUID accountB = UUID.randomUUID();
        UUID retiredLogin = sessions.currentSnapshot().getSessionEpoch();
        sessions.logout(retiredLogin);
        UUID nextLogin = sessions.currentSnapshot().getSessionEpoch();
        sessions.acceptVerified(nextLogin, accountB);
        SessionSnapshot active = sessions.currentSnapshot();

        sessions.acceptVerified(retiredLogin, accountA);

        assertEquals(SessionRepository.State.AUTHENTICATED, active.getState());
        assertEquals(accountB, active.getCurrentUserId());
        assertNotEquals(nextLogin, active.getSessionEpoch());
        assertSame(active, sessions.currentSnapshot());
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
