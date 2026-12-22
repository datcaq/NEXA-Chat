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
    enum Search { INITIAL, LOADING, RESULT, EMPTY, ERROR, UNAVAILABLE, SESSION_EXPIRED, RATE_LIMITED }
    enum Invite { READY, SENDING, SENT, FRIEND, ERROR, RATE_LIMITED }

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
    private String lastLookup;

    // Only revalidate an existing result. Never resend an invitation or retry a failed search.
    void refreshVisibleResult() {
        if (result != null && search == Search.RESULT && lastLookup != null
                && (invite == Invite.READY || invite == Invite.FRIEND || invite == Invite.SENT)) {
            search(lastLookup, result.id);
        }
    }
    private boolean closed;
    private boolean rejectedSession;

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

    void invalidateSearch() {
        if (closed || rejectedSession) return;
        generation++;
        search = Search.INITIAL;
        lastLookup = null;
        invite = Invite.READY;
        result = null;
        // Preserve operation keys for any invitation whose response is now stale.
        changed.run();
    }

    void search(String canonicalPhone) {
        search(canonicalPhone, null);
    }

    private void search(String canonicalPhone, UUID expectedPeer) {
        if (rejectedSession) return;
        if (closed || !currentScope.getAsBoolean() || repository == null) {
            unavailable();
            return;
        }
        if (search == Search.LOADING || invite == Invite.SENDING) return;
        long request = ++generation;
        lastLookup = canonicalPhone;
        search = Search.LOADING;
        result = null;
        invite = Invite.READY;
        changed.run();
        worker.execute(() -> {
            Optional<ContactRepository.PublicContact> found = Optional.empty();
            IOException failed = null;
            try {
                if (currentScope.getAsBoolean()) found = repository.search(canonicalPhone);
            } catch (IOException e) {
                failed = e;
            }
            var contact = found.orElse(null);
            IOException error = failed;
            owner.execute(() -> {
                if (!accept(request)) return;
                // A number may have been reassigned. Only an explicit search can select a different peer.
                result = contact != null && !account.equals(contact.id)
                        && (expectedPeer == null || expectedPeer.equals(contact.id)) ? contact : null;
                if (handleSessionRejection(error)) return;
                search = isRateLimited(error) ? Search.RATE_LIMITED
                        : error != null ? Search.ERROR : result == null ? Search.EMPTY : Search.RESULT;
                if (result != null) {
                    if (result.friendship == ContactRepository.Friendship.REQUEST_SENT) invite = Invite.SENT;
                    if (result.friendship == ContactRepository.Friendship.FRIEND) invite = Invite.FRIEND;
                }
                changed.run();
            });
        });
    }

    void invite() {
        if (rejectedSession) return;
        if (closed || !currentScope.getAsBoolean()) {
            unavailable();
            return;
        }
        if (result == null || (invite != Invite.READY && invite != Invite.ERROR && invite != Invite.RATE_LIMITED)) return;
        UUID recipient = result.id;
        UUID key = operations.computeIfAbsent(recipient, ignored -> UUID.randomUUID());
        long request = ++generation;
        invite = Invite.SENDING;
        changed.run();
        worker.execute(() -> {
            boolean sent = false;
            IOException failed = null;
            try {
                if (currentScope.getAsBoolean()) {
                    repository.sendFriendRequest(recipient, key);
                    sent = true;
                }
            } catch (IOException e) {
                failed = e;
            }
            boolean confirmed = sent;
            IOException error = failed;
            owner.execute(() -> {
                if (!accept(request)) return;
                if (handleSessionRejection(error)) return;
                invite = confirmed ? Invite.SENT
                        : isRateLimited(error) ? Invite.RATE_LIMITED : Invite.ERROR;
                changed.run();
            });
        });
    }

    private boolean handleSessionRejection(IOException error) {
        if (!(error instanceof ContactRepository.Failure)
                || ((ContactRepository.Failure) error).kind != ContactRepository.Failure.Kind.SESSION_EXPIRED) {
            return false;
        }
        expire();
        return true;
    }

    void expire() {
        if (closed || rejectedSession) return;
        rejectedSession = true;
        ++generation;
        search = Search.SESSION_EXPIRED;
        lastLookup = null;
        invite = Invite.READY;
        result = null;
        operations.clear();
        changed.run();
    }

    private static boolean isRateLimited(IOException error) {
        return error instanceof ContactRepository.Failure
                && ((ContactRepository.Failure) error).kind == ContactRepository.Failure.Kind.RATE_LIMITED;
    }

    void close() {
        closed = true;
        lastLookup = null;
        ++generation;
        result = null;
        operations.clear();
    }

    private void unavailable() {
        if (closed) return;
        ++generation;
        search = Search.UNAVAILABLE;
        lastLookup = null;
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
