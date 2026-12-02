package com.nexa.chat.feature.contacts;

import java.util.Optional;
import java.util.UUID;

/** Opt-in deterministic fixture, scoped to one Home account and excluded from release. */
public final class ContactsRepositoryProvider {
    private ContactsRepositoryProvider() {}

    public static ContactRepository create(boolean demo) {
        return demo ? new FakeContactRepository() : null;
    }

    private static final class FakeContactRepository implements ContactRepository {
        private final UUID target = UUID.randomUUID();
        private final UUID friend = UUID.randomUUID();
        private boolean sent;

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
