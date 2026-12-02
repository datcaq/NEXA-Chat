package com.nexa.chat.feature.contacts;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;

/** Owner-thread state for a single verified account. Never saved to disk or a Bundle. */
final class ContactsWorkflow {
    enum Search { INITIAL, LOADING, RESULT, EMPTY, ERROR, UNAVAILABLE }
    enum Invite { READY, SENDING, SENT, FRIEND, ERROR }

    private final ContactRepository repository;
    private final UUID account;
    private final BooleanSupplier currentScope;
    private final Executor worker;
    private final Executor owner;
    private final Runnable changed;
    private Search search = Search.INITIAL;
    private Invite invite = Invite.READY;
    private ContactRepository.PublicContact result;
    private final Map<UUID, UUID> operations = new HashMap<>();
    private long generation;
    private boolean closed;

    ContactsWorkflow(ContactRepository repository, UUID account, BooleanSupplier currentScope,
                     Executor worker, Executor owner, Runnable changed) {
        this.repository = repository;
        this.account = account;
        this.currentScope = currentScope;
        this.worker = worker;
        this.owner = owner;
        this.changed = changed;
    }

    Search searchState() { return search; }
    Invite inviteState() { return invite; }
    ContactRepository.PublicContact result() { return result; }

    void search(String canonicalPhone) {
        if (closed || !currentScope.getAsBoolean() || repository == null) {
            unavailable();
            return;
        }
        if (search == Search.LOADING || invite == Invite.SENDING) return;
        long request = ++generation;
        search = Search.LOADING;
        result = null;
        invite = Invite.READY;
        changed.run();
        worker.execute(() -> {
            Optional<ContactRepository.PublicContact> found = Optional.empty();
            boolean failed = false;
            try {
                if (currentScope.getAsBoolean()) found = repository.search(canonicalPhone);
            } catch (IOException e) {
                failed = true;
            }
            var contact = found.orElse(null);
            boolean error = failed;
            owner.execute(() -> {
                if (!accept(request)) return;
                result = contact != null && !account.equals(contact.id) ? contact : null;
                search = error ? Search.ERROR : result == null ? Search.EMPTY : Search.RESULT;
                if (result != null) {
                    if (result.friendship == ContactRepository.Friendship.REQUEST_SENT) invite = Invite.SENT;
                    if (result.friendship == ContactRepository.Friendship.FRIEND) invite = Invite.FRIEND;
                }
                changed.run();
            });
        });
    }

    void invite() {
        if (closed || !currentScope.getAsBoolean()) {
            unavailable();
            return;
        }
        if (result == null || (invite != Invite.READY && invite != Invite.ERROR)) return;
        UUID recipient = result.id;
        UUID key = operations.computeIfAbsent(recipient, ignored -> UUID.randomUUID());
        long request = ++generation;
        invite = Invite.SENDING;
        changed.run();
        worker.execute(() -> {
            boolean sent = false;
            try {
                if (currentScope.getAsBoolean()) {
                    repository.sendFriendRequest(recipient, key);
                    sent = true;
                }
            } catch (IOException e) {
                // Explicit retry reuses the original operation identity.
            }
            boolean confirmed = sent;
            owner.execute(() -> {
                if (!accept(request)) return;
                invite = confirmed ? Invite.SENT : Invite.ERROR;
                changed.run();
            });
        });
    }

    void close() {
        closed = true;
        ++generation;
        result = null;
        operations.clear();
    }

    private void unavailable() {
        if (closed) return;
        ++generation;
        search = Search.UNAVAILABLE;
        invite = Invite.READY;
        result = null;
        operations.clear();
        changed.run();
    }

    private boolean accept(long request) {
        if (closed || generation != request) return false;
        if (currentScope.getAsBoolean()) return true;
        unavailable();
        return false;
    }
}
