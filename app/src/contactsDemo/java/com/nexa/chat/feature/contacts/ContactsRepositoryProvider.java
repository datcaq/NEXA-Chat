package com.nexa.chat.feature.contacts;

/** Opt-in deterministic fixture, scoped to one Home account and excluded from release. */
public final class ContactsRepositoryProvider {
    private ContactsRepositoryProvider() {}

    public static ContactRepository create(boolean demo, java.util.UUID account) {
        return demo ? new FakeContactRepository(account) : null;
    }
}
