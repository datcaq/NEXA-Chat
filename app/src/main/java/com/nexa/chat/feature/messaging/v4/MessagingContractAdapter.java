package com.nexa.chat.feature.messaging.v4;

import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Scope;
import java.util.*;
import java.util.function.Supplier;

/** Serial adapter for a proposed typed transport. Only a verified complete snapshot commits state. */
public final class MessagingContractAdapter implements AutoCloseable {
    public interface Source extends MessagingContract {
        Runnable subscribe(Scope session, Receiver receiver);
    }

    public interface Receiver {
        void snapshot(Scope session, long revision, List<MessagingContract.Request> requests, Map<UUID, UUID> archive);
        void rejected(MessagingContract.Command command);
        default void failed() {}
    }

    private final Scope session;
    private final Supplier<Scope> current;
    private final Source source;
    private final MessagingRepository repository;
    private Runnable unsubscribe = () -> {};
    private boolean closed;

    public MessagingContractAdapter(Scope session, Supplier<Scope> current, Source authorizedSource) {
        this.session = Objects.requireNonNull(session);
        this.current = Objects.requireNonNull(current);
        this.source = authorizedSource;
        repository = new MessagingRepository(session, current,
                authorizedSource == null ? MessagingContract.OFF : authorizedSource);
    }

    public MessagingRepository repository() { return repository; }

    private Runnable changed = () -> {};
    private Runnable failed = () -> {};
    public void observe(Runnable listener) { changed = Objects.requireNonNull(listener); }
    public void onFailure(Runnable listener) { failed = Objects.requireNonNull(listener); }

    public void disconnect() {
        repository.reconnect();
        Runnable cancel = unsubscribe;
        unsubscribe = () -> {};
        cancel.run();
    }

    public boolean connect() {
        if (closed || source == null) return false;
        if (!session.equals(current.get())) { close(); return false; }
        disconnect();
        Object ticket = repository.generation();
        Runnable cancel = source.subscribe(session, new Receiver() {
            @Override public void snapshot(Scope owner, long revision,
                    List<MessagingContract.Request> requests, Map<UUID, UUID> archive) {
                if (!session.equals(current.get())) close();
                else if (repository.replace(ticket, owner, revision, requests, archive)) changed.run();
            }
            @Override public void rejected(MessagingContract.Command command) {
                if (!repository.rejected(ticket, command)) return;
                if (command.action == MessagingContract.Action.ARCHIVE
                        || command.action == MessagingContract.Action.UNARCHIVE) {
                    // A definitive rejection (including 409) retires this operation. Reconcile first.
                    connect();
                    changed.run();
                }
            }
            @Override public void failed() {
                if (closed || ticket != repository.generation()) return;
                if (!session.equals(current.get())) { close(); return; }
                disconnect();
                failed.run();
            }
        });
        if (closed || ticket != repository.generation()) { cancel.run(); return false; }
        unsubscribe = cancel;
        return true;
    }

    @Override public void close() {
        if (closed) return;
        closed = true;
        changed = () -> {};
        failed = () -> {};
        repository.close();
        unsubscribe.run();
        unsubscribe = () -> {};
    }
}
