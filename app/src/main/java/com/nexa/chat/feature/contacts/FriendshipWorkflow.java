package com.nexa.chat.feature.contacts;

import static com.nexa.chat.feature.contacts.FriendshipRepository.*;

import java.io.IOException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;

/** Owner-thread state. Responses and operation IDs are never put into saved instance state. */
final class FriendshipWorkflow {
    enum State { UNAVAILABLE, LOADING, READY, SAVING, LOAD_ERROR, ACTION_ERROR, RATE_LIMITED, EXPIRED }

    private final FriendshipRepository repository;
    private final UUID account;
    private final BooleanSupplier scope;
    private final Executor worker;
    private final Executor owner;
    private final Runnable changed;
    private boolean closed;
    private boolean expired;
    private long revision;
    private State state = State.UNAVAILABLE;
    private List<Invitation> inbox = java.util.Collections.emptyList();
    private List<Person> friends = java.util.Collections.emptyList();
    private Pending pending;

    FriendshipWorkflow(FriendshipRepository repository, UUID account, BooleanSupplier scope,
                       Executor worker, Executor owner, Runnable changed) {
        this.repository = repository;
        this.account = account;
        this.scope = scope;
        this.worker = worker;
        this.owner = owner;
        this.changed = changed;
    }

    State state() { return state; }
    List<Invitation> inbox() { return inbox; }
    List<Person> friends() { return friends; }

    boolean canMessage(UUID peer) {
        return checkScope() && state == State.READY
                && friends.stream().anyMatch(friend -> friend.id.equals(peer));
    }

    void refreshAfterPolicyChange() {
        if (state == State.LOADING && pending == null) {
            // Supersede an in-flight snapshot taken under the previous policy.
            revision++;
            state = State.READY;
        }
        refresh();
    }

    void refresh() {
        if (!checkScope() || repository == null || pending != null
                || state == State.LOADING || state == State.SAVING) return;
        long request = ++revision;
        update(State.LOADING);
        worker.execute(() -> {
            Snapshot result = null;
            IOException failure = null;
            try {
                if (scope.getAsBoolean()) result = repository.loadFriendships();
            } catch (IOException e) {
                failure = e;
            }
            Snapshot data = result;
            IOException error = failure;
            owner.execute(() -> {
                if (!accept(request)) return;
                if (data == null) {
                    failed(error, State.LOAD_ERROR);
                    return;
                }
                inbox = java.util.Collections.unmodifiableList(data.inbox.stream().filter(this::belongsToInbox)
                        .collect(java.util.stream.Collectors.toList()));
                friends = java.util.Collections.unmodifiableList(data.friends.stream().filter(person -> !account.equals(person.id))
                        .collect(java.util.stream.Collectors.toList()));
                update(State.READY);
            });
        });
    }

    void respond(UUID invitation, Response response) {
        if (!checkScope() || state != State.READY || pending != null
                || inbox.stream().noneMatch(row -> row.id.equals(invitation) && belongsToInbox(row))) return;
        pending = new Pending(invitation, response);
        sendPending();
    }

    void retry() {
        if (!checkScope() || (state != State.ACTION_ERROR && state != State.LOAD_ERROR
                && state != State.RATE_LIMITED)) return;
        if (pending == null) refresh();
        else sendPending();
    }

    private void sendPending() {
        Pending operation = pending;
        long request = ++revision;
        update(State.SAVING);
        worker.execute(() -> {
            IOException failure = null;
            boolean confirmed = false;
            try {
                if (scope.getAsBoolean()) {
                    repository.respond(operation.invitation, operation.response, operation.id);
                    confirmed = true;
                }
            } catch (IOException e) {
                failure = e;
            }
            boolean success = confirmed;
            IOException error = failure;
            owner.execute(() -> {
                if (!accept(request)) return;
                if (!success) {
                    failed(error, State.ACTION_ERROR);
                    return;
                }
                pending = null;
                inbox = java.util.Collections.emptyList();
                friends = java.util.Collections.emptyList();
                state = State.READY;
                refresh();
            });
        });
    }

    private boolean belongsToInbox(Invitation invitation) {
        return account.equals(invitation.recipient) && !account.equals(invitation.sender.id);
    }

    private void failed(IOException error, State fallback) {
        if (error instanceof ContactRepository.Failure) {
            var kind = ((ContactRepository.Failure) error).kind;
            if (kind == ContactRepository.Failure.Kind.SESSION_EXPIRED) {
                expire();
                return;
            }
            if (kind == ContactRepository.Failure.Kind.RATE_LIMITED) {
                update(State.RATE_LIMITED);
                return;
            }
        }
        update(fallback);
    }

    boolean checkScope() {
        if (closed || expired) return false;
        if (scope.getAsBoolean()) return true;
        expire();
        return false;
    }

    private boolean accept(long request) {
        return revision == request && checkScope();
    }

    void expire() {
        if (closed || expired) return;
        expired = true;
        clear();
        update(State.EXPIRED);
    }

    void close() {
        closed = true;
        clear();
    }

    private void clear() {
        ++revision;
        pending = null;
        inbox = java.util.Collections.emptyList();
        friends = java.util.Collections.emptyList();
    }

    private void update(State next) {
        state = next;
        changed.run();
    }

    private static final class Pending {
        final UUID invitation;
        final Response response;
        final UUID id = UUID.randomUUID();

        Pending(UUID invitation, Response response) {
            this.invitation = invitation;
            this.response = response;
        }
    }
}
