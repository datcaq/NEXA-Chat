package com.nexa.chat.feature.contacts;

import java.io.IOException;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Optional account-scoped Contacts capability. Implementations enforce recipient ownership. */
public interface FriendshipRepository extends ContactRepository {
    Snapshot loadFriendships() throws IOException;
    void respond(UUID invitationId, Response response, UUID operationId) throws IOException;

    enum Response { ACCEPT, REJECT }

    final class Person {
        final UUID id;
        final String displayName;

        public final String avatarRef;
        public Person(UUID id, String displayName) { this(id, displayName, null); }
        Person(UUID id, String displayName, String ref) {
            this.avatarRef = ref;
            this.id = Objects.requireNonNull(id);
            this.displayName = Objects.requireNonNull(displayName);
        }
    }

    /** The inbox only represents current incoming PENDING invitations. */
    final class Invitation {
        final UUID id;
        final UUID recipient;
        final Person sender;

        public Invitation(UUID id, UUID recipient, Person sender) {
            this.id = Objects.requireNonNull(id);
            this.recipient = Objects.requireNonNull(recipient);
            this.sender = Objects.requireNonNull(sender);
        }
    }

    final class Snapshot {
        final List<Invitation> inbox;
        final List<Person> friends;

        public Snapshot(List<Invitation> inbox, List<Person> friends) {
            this.inbox = java.util.Collections.unmodifiableList(new java.util.ArrayList<>(inbox));
            this.friends = java.util.Collections.unmodifiableList(new java.util.ArrayList<>(friends));
        }
    }
}
