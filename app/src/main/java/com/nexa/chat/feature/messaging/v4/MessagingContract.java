package com.nexa.chat.feature.messaging.v4;

import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Scope;
import java.util.*;

/** Proposed typed adapter boundary. No path, wire value or capability is assumed. */
public interface MessagingContract {
    enum Action { REQUEST, ACCEPT, REJECT, ARCHIVE, UNARCHIVE }
    enum Status { PENDING, ACCEPTED, REJECTED, EXPIRED }

    final class Request {
        public final UUID id, sender, recipient;
        public final long revision;
        public final Status status;
        public final boolean unread;

        public Request(UUID id, UUID sender, UUID recipient, long revision, Status status, boolean unread) {
            this.id = Objects.requireNonNull(id);
            this.sender = Objects.requireNonNull(sender);
            this.recipient = Objects.requireNonNull(recipient);
            if (recipient.equals(sender) || revision < 0) throw new IllegalArgumentException();
            this.revision = revision;
            this.status = Objects.requireNonNull(status);
            this.unread = unread;
        }
    }

    final class Command {
        public final Scope scope;
        public final UUID operation = UUID.randomUUID();
        // Recipient for REQUEST, request ID for decisions, conversation for preferences.
        public final UUID target, authorityId;
        public final Action action;
        public final Long expectedRevision;
        Command(Scope scope, UUID target, Action action, Long revision, UUID authorityId) {
            this.scope = scope;
            this.target = target;
            this.action = action;
            this.authorityId = authorityId;
            this.expectedRevision = revision;
        }
    }

    // True only after submission. An ambiguous result must retry the same command.
    boolean submit(Command command);
    default boolean includesRequests() { return true; }
    MessagingContract OFF = command -> false;
}
