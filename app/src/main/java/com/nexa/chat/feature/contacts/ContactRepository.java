package com.nexa.chat.feature.contacts;

import java.io.IOException;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** One authenticated account's Contacts operations. Call on a worker thread. */
public interface ContactRepository {
    Optional<PublicContact> search(String canonicalPhone) throws IOException;
    void sendFriendRequest(UUID recipient, UUID operationId) throws IOException;

    final class Failure extends IOException {
        public enum Kind { SESSION_EXPIRED, RATE_LIMITED }
        final Kind kind;

        public Failure(Kind kind) {
            super(Objects.requireNonNull(kind).name());
            this.kind = kind;
        }
    }

    enum Friendship { AVAILABLE, REQUEST_SENT, FRIEND }

    final class PublicContact {
        final UUID id;
        final String displayName;
        final Friendship friendship;

        public PublicContact(UUID id, String displayName, Friendship friendship) {
            this.id = Objects.requireNonNull(id);
            this.displayName = Objects.requireNonNull(displayName);
            this.friendship = Objects.requireNonNull(friendship);
        }
    }
}
