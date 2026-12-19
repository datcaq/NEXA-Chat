package com.nexa.chat.feature.contacts;

import static org.junit.Assert.*;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.nexa.chat.BuildConfig;
import com.nexa.chat.feature.auth.session.ForegroundAuthSession;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Assume;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class ContactsDeviceHttpTest {
    @Test public void verifiedAccountsExchangeInvitationAndLogoutRetiresOldScope() throws Exception {
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        String password = com.nexa.chat.fixture.DisposableAuthFixture.argument("contactsFixturePassword");
        // Keep the original shared fixture option, but allow independently issued credentials.
        String peerPassword = com.nexa.chat.fixture.DisposableAuthFixture.argument("contactsFixturePasswordB");
        Assume.assumeTrue(BuildConfig.CONTACTS_REMOTE && !BuildConfig.CONTACTS_DEMO
                && com.nexa.chat.fixture.DisposableAuthFixture.enabled() && password != null);
        String phoneA = com.nexa.chat.fixture.DisposableAuthFixture.argument("contactsFixtureA");
        String phoneB = com.nexa.chat.fixture.DisposableAuthFixture.argument("contactsFixtureB");
        var a = new ForegroundAuthSession(BuildConfig.AUTH_BASE_URL);
        var b = new ForegroundAuthSession(BuildConfig.AUTH_BASE_URL);
        try {
            login(a, phoneA, password);
            login(b, phoneB, peerPassword == null ? password : peerPassword);
            var aScope = a.sessions().currentSnapshot();
            var bScope = b.sessions().currentSnapshot();
            assertNotEquals(aScope.getCurrentUserId(), bScope.getCurrentUserId());
            var aContacts = ContactsV1Wire.bind(BuildConfig.AUTH_BASE_URL, a, aScope);
            var bContacts = ContactsV1Wire.bind(BuildConfig.AUTH_BASE_URL, b, bScope);
            var before = new java.util.HashSet<UUID>();
            for (var row : bContacts.loadFriendships().friends) assertTrue(before.add(row.id));
            assertFalse(before.contains(aScope.getCurrentUserId()));
            var peer = aContacts.search(phoneB).orElseThrow();
            assertEquals(bScope.getCurrentUserId(), peer.id);
            UUID invite = UUID.randomUUID();
            aContacts.sendFriendRequest(peer.id, invite);
            aContacts.sendFriendRequest(peer.id, invite);
            assertTrue(aContacts.loadFriendships().inbox.isEmpty());
            var incoming = bContacts.loadFriendships().inbox;
            assertEquals(1, incoming.size());
            assertEquals(invite, incoming.get(0).id);
            assertEquals(aScope.getCurrentUserId(), incoming.get(0).sender.id);
            bContacts.respond(invite, FriendshipRepository.Response.ACCEPT, UUID.randomUUID());
            assertTrue(bContacts.loadFriendships().inbox.isEmpty());
            assertEquals(1L, aContacts.loadFriendships().friends.stream()
                    .filter(row -> bScope.getCurrentUserId().equals(row.id)).count());
            assertEquals(1L, bContacts.loadFriendships().friends.stream()
                    .filter(row -> aScope.getCurrentUserId().equals(row.id)).count());
            instrumentation.runOnMainSync(a::logout);
            assertThrows(ContactRepository.Failure.class, aContacts::loadFriendships);
            var expected = new java.util.HashSet<>(before);
            expected.add(aScope.getCurrentUserId());
            var afterLogout = new java.util.HashSet<UUID>();
            for (var row : bContacts.loadFriendships().friends) assertTrue(afterLogout.add(row.id));
            assertEquals(expected, afterLogout);
        } finally {
            instrumentation.runOnMainSync(() -> { a.close(); b.close(); });
        }
    }

    private static void login(ForegroundAuthSession auth, String phone, String password) throws Exception {
        var done = new CountDownLatch(1);
        var result = new AtomicReference<ForegroundAuthSession.Result>();
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> auth.login(phone, password, value -> {
            result.set(value);
            done.countDown();
        }));
        assertTrue("Verified login did not complete", done.await(20, TimeUnit.SECONDS));
        assertEquals(ForegroundAuthSession.Result.SUCCESS, result.get());
    }
}
