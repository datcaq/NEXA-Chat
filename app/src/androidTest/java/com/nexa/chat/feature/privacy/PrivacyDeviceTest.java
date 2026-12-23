package com.nexa.chat.feature.privacy;

import static org.junit.Assert.*;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static androidx.test.espresso.action.ViewActions.click;

import android.widget.*;
import androidx.test.core.app.ActivityScenario;
import androidx.test.platform.app.InstrumentationRegistry;
import com.nexa.chat.MainActivity;
import com.nexa.chat.R;
import com.nexa.chat.feature.auth.session.ForegroundAuthSession.SelfProfile;
import com.nexa.chat.feature.contacts.ContactsFragment;
import com.nexa.chat.feature.contacts.FriendshipRepository;
import com.nexa.chat.feature.profile.ProfileFragment;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import okhttp3.*;
import org.junit.*;

public class PrivacyDeviceTest {
    private final UUID account = UUID.randomUUID(), peer = UUID.randomUUID();
    private final BlockingQueue<Runnable> responses = new LinkedBlockingQueue<>();
    private final AtomicInteger writes = new AtomicInteger();
    private PrivacyModel model;
    private volatile boolean failReads;

    @Before public void setup() {
        var client = new OkHttpClient.Builder().addInterceptor(chain -> {
            Request r = chain.request();
            boolean read = r.method().equals("GET");
            if (!read) writes.incrementAndGet();
            boolean discovery = r.url().encodedPath().endsWith("/privacy");
            String json = discovery ? read ? "{\"discoverable\":false,\"version\":4}"
                    : "{\"discoverable\":true,\"version\":5}" : read ? "{\"blocked\":false}" : "";
            return new Response.Builder().request(r).protocol(Protocol.HTTP_1_1)
                    .code(read && failReads ? 503 : discovery || read ? 200 : 204).message("test")
                    .body(ResponseBody.create(json, MediaType.get("application/json"))).build();
        }).build();
        model = new PrivacyModel(account, UUID.randomUUID(), () -> true, client, HttpUrl.get("https://example.invalid"), responses::add);
    }

    @After public void retire() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(model::onCleared);
    }

    private void deliver() throws Exception {
        Runnable task = responses.poll(8, TimeUnit.SECONDS);
        assertNotNull(task);
        InstrumentationRegistry.getInstrumentation().runOnMainSync(task);
    }

    private void mountProfile(MainActivity a) {
        try {
            var fragment = ProfileFragment.forVerified(SelfProfile.parse("{\"id\":\"" + account
                    + "\",\"displayName\":\"An\",\"bio\":null,\"avatarUrl\":null,"
                    + "\"profileComplete\":true,\"version\":88}", account));
            fragment.bindPrivacy(model);
            a.getSupportFragmentManager().beginTransaction().replace(R.id.main_content, fragment).commitNow();
        } catch (java.io.IOException failure) { throw new AssertionError(failure); }
    }

    @Test public void privacyRotationKeepsPendingIntentWithoutDuplicatePatch() throws Exception {
        try (var host = ActivityScenario.launch(MainActivity.class)) {
            host.onActivity(this::mountProfile);
            deliver();
            host.onActivity(a -> {
                a.findViewById(R.id.privacy_action).performClick();
                assertFalse(a.findViewById(R.id.privacy_action).isEnabled());
                assertEquals(Boolean.FALSE, model.discovery.value());
            });
            host.recreate();
            host.onActivity(this::mountProfile);
            deliver();
            host.onActivity(a -> {
                assertEquals(Boolean.TRUE, model.discovery.value());
                assertEquals(1, writes.get());
                assertEquals(a.getString(R.string.privacy_disable),
                        ((TextView) a.findViewById(R.id.privacy_action)).getText().toString());
                assertTrue(a.findViewById(R.id.profile_settings).isEnabled());
            });
        }
    }

    @Test public void confirmedFriendBlockSurvivesRotationWithoutOpeningDirect() throws Exception {
        exerciseFriend(false);
    }

    @Test public void unknownBlockStateDisablesDirectUntilFreshGet() throws Exception {
        exerciseFriend(true);
    }

    private void exerciseFriend(boolean checkReadFailure) throws Exception {
        var loaded = new CountDownLatch(1);
        var repo = new FriendshipRepository() {
            public Snapshot loadFriendships() {
                return new Snapshot(List.of(), List.of(new Person(peer, "Friend")));
            }
            public Optional<PublicContact> search(String phone) { return Optional.empty(); }
            public void respond(UUID id, Response response, UUID key) { fail(); }
            public void sendFriendRequest(UUID id, UUID key) { fail(); }
        };
        try (var host = ActivityScenario.launch(MainActivity.class)) {
            host.onActivity(a -> {
                var contacts = new ContactsFragment(repo, account, () -> true, false, id -> fail());
                contacts.bindPrivacy(model);
                a.getSupportFragmentManager().beginTransaction().replace(R.id.main_content, contacts).commitNow();
                LinearLayout rows = a.findViewById(R.id.contacts_friend_rows);
                rows.getViewTreeObserver().addOnGlobalLayoutListener(() -> {
                    if (rows.getChildCount() == 1) loaded.countDown();
                });
            });
            assertTrue(loaded.await(8, TimeUnit.SECONDS));
            host.onActivity(a -> {
                LinearLayout rows = a.findViewById(R.id.contacts_friend_rows);
                ((LinearLayout) rows.getChildAt(0)).getChildAt(2).performClick();
            });
            deliver();
            if (checkReadFailure) {
                failReads = true;
                host.onActivity(a -> model.friend(peer, "Friend").reload());
                deliver();
                onView(withId(android.R.id.button1)).inRoot(isDialog()).check(
                        androidx.test.espresso.assertion.ViewAssertions.matches(
                                org.hamcrest.Matchers.not(androidx.test.espresso.matcher.ViewMatchers.isEnabled())));
                failReads = false;
                onView(withId(android.R.id.button3)).inRoot(isDialog()).perform(click());
                deliver();
                onView(withId(android.R.id.button1)).inRoot(isDialog()).check(
                        androidx.test.espresso.assertion.ViewAssertions.matches(
                                androidx.test.espresso.matcher.ViewMatchers.isEnabled()));
                assertEquals(0, writes.get());
                return;
            }
            onView(withId(android.R.id.button3)).inRoot(isDialog()).perform(click());
            assertEquals(0, writes.get());
            onView(withId(android.R.id.button1)).inRoot(isDialog()).perform(click());
            host.recreate();
            deliver();
            host.onActivity(a -> {
                assertEquals(1, writes.get());
                assertEquals(peer, model.outgoing().get(0).peer);
                assertTrue(model.outgoing().get(0).value());
            });
        }
    }
}
