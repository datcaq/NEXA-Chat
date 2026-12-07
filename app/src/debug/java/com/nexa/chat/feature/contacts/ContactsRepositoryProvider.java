package com.nexa.chat.feature.contacts;

import java.util.Optional;
import java.util.UUID;

/** Opt-in deterministic fixture, scoped to one Home account and excluded from release. */
public final class ContactsRepositoryProvider {
    private ContactsRepositoryProvider() {}

    public static ContactRepository create(boolean demo, java.util.UUID account) {
        return demo ? new FakeContactRepository(account) : null;
    }

    private static final class FakeContactRepository implements FriendshipRepository {
        private final UUID target = UUID.randomUUID();
        private final UUID friend = UUID.randomUUID();
        private final UUID account;
        private final UUID request = UUID.randomUUID();
        private final UUID secondRequest = UUID.randomUUID();
        private final Person firstSender = new Person(UUID.randomUUID(), "Jordan Example");
        private final Person secondSender = new Person(UUID.randomUUID(), "Casey Example");
        private final java.util.Map<UUID, Response> responses = new java.util.HashMap<>();
        private final java.util.Map<UUID, UUID> operations = new java.util.HashMap<>();
        private boolean sent;

        FakeContactRepository(UUID account) {
            this.account = java.util.Objects.requireNonNull(account);
        }

        @Override public Snapshot loadFriendships() {
            var inbox = new java.util.ArrayList<Invitation>();
            var friends = new java.util.ArrayList<Person>();
            friends.add(new Person(friend, "Sam Example"));
            addFixture(request, firstSender, inbox, friends);
            addFixture(secondRequest, secondSender, inbox, friends);
            return new Snapshot(inbox, friends);
        }

        private void addFixture(UUID id, Person sender, java.util.List<Invitation> inbox,
                                java.util.List<Person> friends) {
            var response = responses.get(id);
            if (response == null) inbox.add(new Invitation(id, account, sender));
            else if (response == Response.ACCEPT) friends.add(sender);
        }

        @Override public void respond(UUID invitation, Response response, UUID operationId)
                throws java.io.IOException {
            if (!request.equals(invitation) && !secondRequest.equals(invitation)) {
                throw new java.io.IOException("Fixture invitation unavailable");
            }
            if (responses.containsKey(invitation)) {
                if (response == responses.get(invitation)
                        && invitation.equals(operations.get(operationId))) return;
                throw new java.io.IOException("Fixture invitation already resolved");
            }
            if (operations.containsKey(operationId)) throw new java.io.IOException("Duplicate operation");
            responses.put(invitation, response);
            operations.put(operationId, invitation);
        }

        @Override public Optional<PublicContact> search(String phone) {
            if ("+442079460958".equals(phone)) {
                return Optional.of(new PublicContact(friend, "Sam Example", Friendship.FRIEND));
            }
            if (!"+12025550123".equals(phone)) return Optional.empty();
            return Optional.of(new PublicContact(target, "Alex Example",
                    sent ? Friendship.REQUEST_SENT : Friendship.AVAILABLE));
        }

        @Override public void sendFriendRequest(UUID recipient, UUID operationId)
                throws java.io.IOException {
            if (!target.equals(recipient)) throw new java.io.IOException("Fixture recipient unavailable");
            sent = true;
        }
    }
}
