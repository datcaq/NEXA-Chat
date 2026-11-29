package com.nexa.chat.core.session;

import com.nexa.chat.feature.auth.session.SessionAccessPolicy;
import com.nexa.chat.feature.auth.session.SessionRepository;
import com.nexa.chat.feature.auth.session.SessionSnapshot;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executor;

/**
 * TV1 shell composition for an injected authoritative session source. Use on the owner thread.
 * This UI-only adapter owns no feature resources and does not initiate authentication or restore.
 */
final class ShellSessionAdmission implements AutoCloseable {
    enum Route { CHECK_SESSION, AUTH, HOME }

    private final SessionRepository repository;
    private final SessionCoordinator coordinator;
    private final Runnable onChanged;
    private boolean closed;

    ShellSessionAdmission(Optional<SessionRepository> source, Executor ownerExecutor,
                          Runnable onChanged) {
        this.repository = source.orElse(null);
        this.onChanged = Objects.requireNonNull(onChanged);
        Objects.requireNonNull(ownerExecutor);
        coordinator = repository == null ? null : new SessionCoordinator(repository,
                work -> ownerExecutor.execute(() -> {
                    work.run();
                    if (!closed) {
                        this.onChanged.run();
                    }
                }),
                (userId, epoch) -> Optional.empty());
    }

    void start() {
        if (!closed && coordinator != null) {
            coordinator.start();
        }
        if (!closed) {
            onChanged.run();
        }
    }

    /** Route is for presentation. Mounting Home also requires currentHomeScope(). */
    Route route() {
        if (closed) {
            return Route.CHECK_SESSION;
        }
        if (coordinator == null) {
            return Route.AUTH;
        }
        SessionAccessPolicy.Destination destination = coordinator.destination();
        if (destination == SessionAccessPolicy.Destination.AUTH) {
            return Route.AUTH;
        }
        return destination == SessionAccessPolicy.Destination.HOME && currentHomeScope().isPresent()
                ? Route.HOME : Route.CHECK_SESSION;
    }

    /** Re-read before mounting protected UI. A captured scope is not a credential. */
    Optional<SessionSnapshot> currentHomeScope() {
        if (closed || coordinator == null) {
            return Optional.empty();
        }
        SessionSnapshot before = repository.currentSnapshot();
        if (before == null || before.getState() != SessionRepository.State.AUTHENTICATED
                || coordinator.destination() != SessionAccessPolicy.Destination.HOME) {
            return Optional.empty();
        }
        SessionSnapshot latest = repository.currentSnapshot();
        return matches(latest, before.getCurrentUserId(), before.getSessionEpoch())
                ? Optional.of(latest) : Optional.empty();
    }

    /** Check again on the owner thread immediately before applying a scoped callback. */
    boolean admits(UUID userId, UUID epoch) {
        return currentHomeScope().filter(snapshot -> matches(snapshot, userId, epoch)).isPresent();
    }

    void logout(UUID expectedEpoch) {
        if (!closed && repository != null) {
            repository.logout(expectedEpoch);
            onChanged.run();
        }
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        if (coordinator != null) {
            coordinator.close();
        }
    }

    private static boolean matches(SessionSnapshot snapshot, UUID userId, UUID epoch) {
        return snapshot != null && snapshot.isAuthenticatedIn(epoch)
                && snapshot.getCurrentUserId().equals(userId);
    }
}
