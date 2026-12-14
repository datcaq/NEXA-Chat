package com.nexa.chat.core.session;

import static com.nexa.chat.core.session.ShellSessionAdmission.Route.AUTH;
import static com.nexa.chat.core.session.ShellSessionAdmission.Route.CHECK_SESSION;
import static com.nexa.chat.core.session.ShellSessionAdmission.Route.HOME;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.nexa.chat.feature.auth.session.SessionRepository;
import com.nexa.chat.feature.auth.session.SessionSnapshot;

import org.junit.Test;

import java.util.ArrayDeque;
import java.util.Optional;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicInteger;

public class ShellSessionAdmissionTest {
    @Test
    public void missingRuntimeOnlyOffersAuthAndNeverCreatesAScope() {
        try (ShellSessionAdmission shell = new ShellSessionAdmission(
                Optional.empty(), Runnable::run, () -> {})) {
            shell.start();
            assertEquals(AUTH, shell.route());
            assertFalse(shell.currentHomeScope().isPresent());
        }
    }

    @Test
    public void readBarrierBlocksNewAccountUntilCoordinatorAndRejectsOldCallbackImmediately() {
        Queue<Runnable> queue = new ArrayDeque<>();
        Fixture source = new Fixture();
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        UUID firstEpoch = UUID.randomUUID();
        UUID secondEpoch = UUID.randomUUID();
        try (ShellSessionAdmission shell = new ShellSessionAdmission(
                Optional.of(source), queue::add, () -> {})) {
            shell.start();
            source.publish(new SessionSnapshot(SessionRepository.State.AUTHENTICATED, a, firstEpoch));
            drain(queue);
            assertEquals(HOME, shell.route());
            assertTrue(shell.admits(a, firstEpoch));

            source.publish(new SessionSnapshot(SessionRepository.State.AUTHENTICATED, b, secondEpoch));
            assertEquals(CHECK_SESSION, shell.route());
            assertFalse(shell.admits(a, firstEpoch));
            assertFalse(shell.admits(b, secondEpoch));
            drain(queue);
            assertTrue(shell.admits(b, secondEpoch));
            assertFalse(shell.admits(a, firstEpoch));

            shell.logout(firstEpoch);
            assertTrue(shell.admits(b, secondEpoch));
            shell.logout(secondEpoch);
            assertEquals(AUTH, shell.route());
            assertFalse(shell.admits(b, secondEpoch));
        }
    }

    @Test
    public void closedCompositionDoesNotSignalAndReplacementDoesNotInheritAdmission() {
        Queue<Runnable> queue = new ArrayDeque<>();
        AtomicInteger signals = new AtomicInteger();
        Fixture source = new Fixture();
        ShellSessionAdmission old = new ShellSessionAdmission(
                Optional.of(source), queue::add, signals::incrementAndGet);
        old.start();
        UUID account = UUID.randomUUID();
        UUID epoch = UUID.randomUUID();
        source.publish(new SessionSnapshot(SessionRepository.State.AUTHENTICATED, account, epoch));
        drain(queue);
        assertTrue(old.admits(account, epoch));

        source.publish(new SessionSnapshot(SessionRepository.State.UNAVAILABLE, null, epoch));
        old.close();
        int before = signals.get();
        drain(queue);
        assertEquals(before, signals.get());
        try (ShellSessionAdmission replacement = new ShellSessionAdmission(
                Optional.of(source), queue::add, () -> {})) {
            replacement.start();
            drain(queue);
            assertEquals(CHECK_SESSION, replacement.route());
            assertFalse(replacement.admits(account, epoch));
        }
    }

    private static void drain(Queue<Runnable> queue) {
        while (!queue.isEmpty()) {
            queue.remove().run();
        }
    }

    private static final class Fixture implements SessionRepository {
        private SessionSnapshot snapshot = new SessionSnapshot(State.CHECKING, null, UUID.randomUUID());
        private Executor executor;
        private Observer observer;

        @Override
        public SessionSnapshot currentSnapshot() {
            return snapshot;
        }

        @Override
        public Subscription observe(Executor callbackExecutor, Observer callback) {
            executor = callbackExecutor;
            observer = callback;
            publish(snapshot);
            return () -> observer = null;
        }

        void publish(SessionSnapshot next) {
            snapshot = next;
            Observer registered = observer;
            if (registered != null) {
                executor.execute(() -> {
                    if (observer == registered) {
                        registered.onSnapshotChanged(next);
                    }
                });
            }
        }

        @Override
        public void restore(UUID expectedEpoch) {
            throw new AssertionError("Composition must not start restoration");
        }

        @Override
        public void refresh(UUID expectedEpoch) {
            throw new AssertionError("Composition must not start refresh");
        }

        @Override
        public void logout(UUID expectedEpoch) {
            if (snapshot.getSessionEpoch().equals(expectedEpoch)) {
                publish(new SessionSnapshot(State.SIGNED_OUT, null, UUID.randomUUID()));
            }
        }
    }
}
