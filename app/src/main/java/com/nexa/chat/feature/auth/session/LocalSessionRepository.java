package com.nexa.chat.feature.auth.session;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Executor;

/**
 * Process-local session state. Only the foreground verified runtime can admit an identity.
 * Restore and refresh without a verified credential source fail closed.
 */
public final class LocalSessionRepository implements SessionRepository {
    private final Object lock = new Object();
    private final List<Observation> observations = new ArrayList<>();
    private final Runnable afterAdmissionForTest;
    private SessionSnapshot snapshot = new SessionSnapshot(State.CHECKING, null, UUID.randomUUID());

    public LocalSessionRepository() {
        this(null);
    }

    // Package-private seam to pause a test after admission and before observer entry.
    LocalSessionRepository(Runnable afterAdmissionForTest) {
        this.afterAdmissionForTest = afterAdmissionForTest;
    }

    @Override
    public SessionSnapshot currentSnapshot() {
        synchronized (lock) {
            return snapshot;
        }
    }

    @Override
    public Subscription observe(Executor callbackExecutor, Observer observer) {
        Observation observation = new Observation(Objects.requireNonNull(callbackExecutor),
                Objects.requireNonNull(observer));
        synchronized (lock) {
            observations.add(observation);
            observation.enqueue(snapshot);
        }
        observation.schedule();
        return observation;
    }

    @Override
    public void restore(UUID expectedEpoch) {
        unavailable(expectedEpoch);
    }

    @Override
    public void refresh(UUID expectedEpoch) {
        unavailable(expectedEpoch);
    }

    private void unavailable(UUID expectedEpoch) {
        change(expectedEpoch, State.UNAVAILABLE);
    }

    @Override
    public void logout(UUID expectedEpoch) {
        change(expectedEpoch, State.SIGNED_OUT);
    }

    void acceptVerified(UUID expectedEpoch, UUID userId) {
        change(expectedEpoch, State.AUTHENTICATED, Objects.requireNonNull(userId));
    }

    private void change(UUID expectedEpoch, State state) {
        change(expectedEpoch, state, null);
    }

    private void change(UUID expectedEpoch, State state, UUID userId) {
        Objects.requireNonNull(expectedEpoch);
        List<Observation> ready = new ArrayList<>();
        synchronized (lock) {
            if (!snapshot.getSessionEpoch().equals(expectedEpoch)
                    || (state == State.UNAVAILABLE && snapshot.getState() != State.CHECKING)) {
                return;
            }
            UUID epoch = state == State.UNAVAILABLE ? expectedEpoch : UUID.randomUUID();
            snapshot = new SessionSnapshot(state, userId, epoch);
            for (Observation observation : observations) {
                if (observation.enqueue(snapshot)) {
                    ready.add(observation);
                }
            }
        }
        ready.forEach(Observation::schedule);
    }

    private final class Observation implements Subscription {
        private final Executor executor;
        private final Observer observer;
        private final ArrayDeque<SessionSnapshot> pending = new ArrayDeque<>();
        private boolean scheduled;
        private boolean closed;

        Observation(Executor executor, Observer observer) {
            this.executor = executor;
            this.observer = observer;
        }

        // Called under the repository lock. At most one drain is scheduled per subscription.
        boolean enqueue(SessionSnapshot value) {
            pending.addLast(value);
            if (scheduled) {
                return false;
            }
            scheduled = true;
            return true;
        }

        void schedule() {
            try {
                executor.execute(this::drain);
            } catch (java.util.concurrent.RejectedExecutionException rejected) {
                // A closed or rejecting observer must not prevent other observers from running.
                close();
            }
        }

        private void drain() {
            while (true) {
                SessionSnapshot next;
                synchronized (lock) {
                    if (closed || pending.isEmpty()) {
                        scheduled = false;
                        return;
                    }
                    // Admission linearizes at dequeue, using the same lock as close.
                    next = pending.removeFirst();
                }
                if (afterAdmissionForTest != null) {
                    afterAdmissionForTest.run();
                }
                observer.onSnapshotChanged(next);
            }
        }

        @Override
        public void close() {
            synchronized (lock) {
                closed = true;
                observations.remove(this);
                pending.clear();
            }
        }
    }
}
