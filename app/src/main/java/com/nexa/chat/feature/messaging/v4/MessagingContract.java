package com.nexa.chat.feature.messaging.v4;

import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Scope;
import java.util.*;

/** Proposed typed adapter boundary. No path, wire value or capability is assumed. */
public interface MessagingContract {
    enum Action { ACCEPT, DECLINE, ARCHIVE, UNARCHIVE }
    enum Status { PENDING, ACCEPTED, DECLINED, CANCELLED }

    final class Request {
        public final UUID id, sender;
        public final Status status;
        public final boolean unread;

        public Request(UUID id, UUID sender, Status status, boolean unread) {
            this.id = Objects.requireNonNull(id);
            this.sender = Objects.requireNonNull(sender);
            this.status = Objects.requireNonNull(status);
            this.unread = unread;
        }
    }

    final class Command {
        public final Scope scope;
        public final UUID operation = UUID.randomUUID();
        public final UUID target;
        public final Action action;
        public final long expectedRevision;
        Command(Scope scope, UUID target, Action action, long revision) {
            this.scope = scope;
            this.target = target;
            this.action = action;
            this.expectedRevision = revision;
        }
    }

    // True only after submission. An ambiguous result must retry the same command.
    boolean submit(Command command);
    MessagingContract OFF = command -> false;
}
