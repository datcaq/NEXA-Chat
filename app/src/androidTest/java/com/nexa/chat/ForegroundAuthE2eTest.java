package com.nexa.chat;

import static org.junit.Assert.*;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static androidx.test.espresso.matcher.ViewMatchers.withId;

import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.nexa.chat.feature.auth.session.SessionSnapshot;
import com.nexa.chat.feature.home.HomeFragment;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Assume;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public final class ForegroundAuthE2eTest {
    private static com.nexa.chat.feature.auth.session.ForegroundAuthSession owner(
            ActivityScenario<MainActivity> scenario) throws Exception {
        var field = MainActivity.class.getDeclaredField("auth");
        field.setAccessible(true);
        var result = new AtomicReference<com.nexa.chat.feature.auth.session.ForegroundAuthSession>();
        scenario.onActivity(activity -> {
            try {
                result.set((com.nexa.chat.feature.auth.session.ForegroundAuthSession) field.get(activity));
            } catch (IllegalAccessException e) {
                throw new AssertionError(e);
            }
        });
        return result.get();
    }

    @Test public void accountSwitchAndRecreationUseServerVerifiedScopes() throws Exception {
        // The fixture accepts loopback or an explicitly selected disposable HTTPS origin.
        Assume.assumeTrue(fixtureOrigin());
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            SessionSnapshot accountA = login(scenario, fixture("authPhoneA"), fixture("authPasswordA"));
            var auth = owner(scenario);
            var id = accountA.getCurrentUserId();
            var epoch = accountA.getSessionEpoch();
            var sid = auth.serverSessionId(id, epoch).orElseThrow();
            assertFalse(sid.equals(epoch));
            assertFalse(auth.serverSessionId(id, UUID.randomUUID()).isPresent());
            assertFalse(auth.serverSessionId(UUID.randomUUID(), epoch).isPresent());
            onView(withId(R.id.home_tab_menu)).perform(click());
            onView(withId(R.id.home_tab_profile)).perform(click());
            for (int rotation = 0; rotation < 2; rotation++) {
                scenario.recreate();
                assertSameScope(scenario, accountA);
                assertSame(auth, owner(scenario));
                assertTrue(auth.serverSessionId(id, epoch).filter(sid::equals).isPresent());
                scenario.onActivity(activity ->
                        assertEquals(View.VISIBLE, activity.findViewById(R.id.home_panel_profile).getVisibility()));
            }
            onView(withId(R.id.home_tab_menu)).perform(click());
            onView(withId(R.id.menu_logout)).perform(androidx.test.espresso.action.ViewActions.scrollTo(), click());
            onView(withId(android.R.id.button1)).perform(click());
            assertFalse(auth.serverSessionId(id, epoch).isPresent());
            scenario.onActivity(activity -> {
                assertNull(activity.currentForegroundHome());
                assertNull(activity.findViewById(R.id.home_navigation));
                assertNotNull(activity.findViewById(R.id.auth_phone));
            });

            scenario.recreate();
            scenario.onActivity(activity -> {
                assertNull(activity.currentForegroundHome());
                assertNull(activity.findViewById(R.id.home_navigation));
            });

            SessionSnapshot accountB = login(scenario, fixture("authPhoneB"), fixture("authPasswordB"));
            assertNotEquals(accountA.getCurrentUserId(), accountB.getCurrentUserId());
            assertNotEquals(accountA.getSessionEpoch(), accountB.getSessionEpoch());
            assertFalse(owner(scenario).serverSessionId(id, epoch).isPresent());
            assertTrue(owner(scenario).serverSessionId(accountB.getCurrentUserId(),
                    accountB.getSessionEpoch()).filter(value -> !sid.equals(value)).isPresent());

            scenario.recreate();
            assertSameScope(scenario, accountB);
            scenario.onActivity(activity ->
                    assertEquals(View.VISIBLE, activity.findViewById(R.id.home_panel_messages).getVisibility()));
        }
    }

    @Test public void profileDraftSurvivesSameEpochButNotLogoutOrAccountSwitch() throws Exception {
        Assume.assumeTrue(fixtureOrigin());
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            SessionSnapshot first = login(scenario, fixture("authPhoneA"), fixture("authPasswordA"));
            String draft = UUID.randomUUID().toString();
            scenario.onActivity(activity -> {
                activity.findViewById(R.id.home_tab_menu).performClick();
                activity.findViewById(R.id.home_tab_profile).performClick();
                assertTrue(activity.findViewById(R.id.profile_edit).performClick());
                ((EditText) activity.findViewById(R.id.profile_name)).setText(draft);
            });
            scenario.recreate();
            assertSameScope(scenario, first);
            scenario.onActivity(activity -> {
                assertEquals(draft, ((EditText) activity.findViewById(R.id.profile_name)).getText().toString());
            });
            onView(withId(R.id.home_tab_menu)).perform(click());
            onView(withId(R.id.menu_logout)).perform(androidx.test.espresso.action.ViewActions.scrollTo(), click());
            onView(withId(android.R.id.button1))
                    .inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog()).perform(click());
            scenario.onActivity(activity -> {
                assertNull(activity.currentForegroundHome());
                assertNull(activity.findViewById(R.id.profile_name));
            });
            SessionSnapshot next = login(scenario, fixture("authPhoneB"), fixture("authPasswordB"));
            assertNotEquals(first.getCurrentUserId(), next.getCurrentUserId());
            assertNotEquals(first.getSessionEpoch(), next.getSessionEpoch());
            scenario.onActivity(activity -> {
                activity.findViewById(R.id.home_tab_menu).performClick();
                activity.findViewById(R.id.home_tab_profile).performClick();
                var name = (EditText) activity.findViewById(R.id.profile_name);
                assertNotEquals(draft, name.getText().toString());
                assertFalse(name.isEnabled());
            });
        }
    }

    @Test public void productionHostReattachesSameChatAndClosesOnLogoutOrFinish() throws Exception {
        Assume.assumeTrue(BuildConfig.AUTH_BASE_URL.startsWith("http://127.0.0.1:"));
        var authField = MainActivity.class.getDeclaredField("auth");
        authField.setAccessible(true);
        var chatField = MainActivity.class.getDeclaredField("chat");
        chatField.setAccessible(true);
        var attach = MainActivity.class.getDeclaredMethod("reattachMessaging", SessionSnapshot.class,
                com.nexa.chat.feature.messaging.realtime.DirectChatViewModel.class);
        attach.setAccessible(true);
        var chat = new AtomicReference<com.nexa.chat.feature.messaging.realtime.DirectChatViewModel>();
        String draft = "Retained production host draft";
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            SessionSnapshot initial = login(scenario, fixture("authPhoneA"), fixture("authPasswordA"));
            scenario.onActivity(activity -> attachChatFixture(activity, initial, authField, attach, chat));
            onView(androidx.test.espresso.matcher.ViewMatchers.withHint(R.string.messaging_realtime_write))
                    .perform(androidx.test.espresso.action.ViewActions.replaceText(draft));
            for (int rotation = 0; rotation < 2; rotation++) {
                scenario.recreate();
                assertSameScope(scenario, initial);
                scenario.onActivity(activity -> assertSame(chat.get(), activityField(chatField, activity)));
                onView(androidx.test.espresso.matcher.ViewMatchers.withHint(R.string.messaging_realtime_write))
                        .check(androidx.test.espresso.assertion.ViewAssertions.matches(withText(draft)));
            }
            var retired = chat.get();
            scenario.onActivity(activity -> {
                var root = (android.widget.LinearLayout) activity.findViewById(R.id.main_content).getParent();
                root.getChildAt(0).performClick();
                assertNull(activity.currentForegroundHome());
                assertNull(activityField(chatField, activity));
                assertFalse(retired.canReattach(
                        (com.nexa.chat.feature.auth.session.ForegroundAuthSession) activityField(authField, activity),
                        initial));
            });
            scenario.recreate();
            scenario.onActivity(activity -> assertNull(activityField(chatField, activity)));

            SessionSnapshot replacement = login(scenario, fixture("authPhoneB"), fixture("authPasswordB"));
            scenario.onActivity(activity -> {
                assertNull(activityField(chatField, activity));
                attachChatFixture(activity, replacement, authField, attach, chat);
            });
        }
        assertEquals(com.nexa.chat.feature.messaging.realtime.DirectRealtimeClient.State.CLOSED,
                chat.get().changes().getValue().state);
    }

    private static void attachChatFixture(MainActivity activity, SessionSnapshot scope,
            java.lang.reflect.Field authField, java.lang.reflect.Method attach,
            AtomicReference<com.nexa.chat.feature.messaging.realtime.DirectChatViewModel> target) {
        var auth = (com.nexa.chat.feature.auth.session.ForegroundAuthSession) activityField(authField, activity);
        // The production scoped client rejects this different origin before network dispatch.
        // The test exercises the real host/presentation lifecycle with a verified Auth fixture.
        var candidate = new com.nexa.chat.feature.messaging.realtime.DirectChatViewModel(auth,
                "https://127.0.0.1:1", scope.getCurrentUserId(), scope.getSessionEpoch(), UUID.randomUUID());
        try {
            attach.invoke(activity, activity.currentForegroundHome(), candidate);
            target.set(candidate);
        } catch (ReflectiveOperationException failure) {
            candidate.close();
            throw new AssertionError(failure);
        }
    }

    private static Object activityField(java.lang.reflect.Field field, MainActivity activity) {
        try {
            return field.get(activity);
        } catch (IllegalAccessException failure) {
            throw new AssertionError(failure);
        }
    }

    @Test public void revokedBearerFromRealServerCannotOpenHome() throws Exception {
        Assume.assumeTrue(fixtureOrigin()
                && "true".equals(InstrumentationRegistry.getArguments().getString("authRevocationRelay")));
        CountDownLatch denied = new CountDownLatch(1);
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(activity -> {
                TextView feedback = activity.findViewById(R.id.auth_feedback);
                String expected = activity.getString(R.string.auth_session_rejected);
                feedback.addTextChangedListener(new TextWatcher() {
                    @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                    @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                        if (expected.contentEquals(s)) denied.countDown();
                    }
                    @Override public void afterTextChanged(Editable s) {}
                });
                ((EditText) activity.findViewById(R.id.auth_phone)).setText(fixture("authPhoneA"));
                ((EditText) activity.findViewById(R.id.auth_password)).setText(fixture("authPasswordA"));
                activity.findViewById(R.id.auth_submit).performClick();
            });
            assertTrue("Server did not reject the revoked session", denied.await(20, TimeUnit.SECONDS));
            scenario.onActivity(activity -> {
                assertNull(activity.currentForegroundHome());
                assertNull(activity.findViewById(R.id.home_navigation));
                assertTrue(activity.findViewById(R.id.auth_submit).isEnabled());
            });
        }
    }

    @Test public void contactsDemoSearchAndInviteAreScopedToVerifiedHome() throws Exception {
        Assume.assumeTrue(BuildConfig.CONTACTS_DEMO
                && fixtureOrigin());
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            login(scenario, fixture("authPhoneA"), fixture("authPasswordA"));
            onView(withId(R.id.home_tab_contacts)).perform(click());
            CountDownLatch found = new CountDownLatch(1);
            scenario.onActivity(activity -> {
                assertEquals(View.VISIBLE, activity.findViewById(R.id.contacts_demo).getVisibility());
                EditText phone = activity.findViewById(R.id.contacts_phone);
                phone.setText("+1 202 555 0123");
                watch(activity.findViewById(R.id.contacts_result_name), "Alex Example", found);
                activity.findViewById(R.id.contacts_search).performClick();
            });
            assertTrue("Demo result was not displayed", found.await(10, TimeUnit.SECONDS));
            CountDownLatch sent = new CountDownLatch(1);
            scenario.onActivity(activity -> {
                TextView invite = activity.findViewById(R.id.contacts_send_invitation);
                watch(invite, activity.getString(R.string.contacts_invite_sent), sent);
                invite.performClick();
                invite.performClick();
            });
            assertTrue("Demo invitation was not confirmed", sent.await(10, TimeUnit.SECONDS));
            scenario.onActivity(activity ->
                    assertFalse(activity.findViewById(R.id.contacts_send_invitation).isEnabled()));

            onView(withId(R.id.home_tab_menu)).perform(click());
            onView(withId(R.id.menu_logout)).perform(androidx.test.espresso.action.ViewActions.scrollTo(), click());
            onView(withId(android.R.id.button1)).perform(click());
            login(scenario, fixture("authPhoneB"), fixture("authPasswordB"));
            onView(withId(R.id.home_tab_contacts)).perform(click());
            scenario.onActivity(activity ->
                    assertEquals(View.GONE, activity.findViewById(R.id.contacts_result).getVisibility()));
            scenario.recreate();
            scenario.onActivity(activity -> {
                assertNotNull(activity.currentForegroundHome());
                assertNotNull(activity.findViewById(R.id.contacts_screen));
                assertEquals(View.VISIBLE, activity.findViewById(R.id.home_panel_contacts).getVisibility());
                assertEquals(View.GONE, activity.findViewById(R.id.contacts_result).getVisibility());
            });
        }
    }

    @Test public void expiryRetiresRetainedSession() throws Exception {
        Assume.assumeTrue(fixtureOrigin()
                && com.nexa.chat.fixture.DisposableAuthFixture.argument("authShortExpiryPhone") != null);
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            SessionSnapshot scope = login(scenario, fixture("authShortExpiryPhone"), fixture("authPasswordA"));
            scenario.recreate();
            assertSameScope(scenario, scope);
            var auth = owner(scenario);
            awaitSignedOut(scenario, () -> {});
            assertFalse(auth.serverSessionId(scope.getCurrentUserId(), scope.getSessionEpoch()).isPresent());
            scenario.recreate();
            scenario.onActivity(activity -> assertNull(activity.currentForegroundHome()));
        }
    }

    @Test public void currentScopedUnauthorizedRetiresHomeAcrossRecreation() throws Exception {
        Assume.assumeTrue(fixtureOrigin() && BuildConfig.CONTACTS_REMOTE && !BuildConfig.CONTACTS_DEMO
                && com.nexa.chat.fixture.DisposableAuthFixture.argument("authUnauthorizedSearch") != null);
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            SessionSnapshot scope = login(scenario, fixture("authPhoneA"), fixture("authPasswordA"));
            scenario.recreate();
            assertSameScope(scenario, scope);
            onView(withId(R.id.home_tab_contacts)).perform(click());
            awaitSignedOut(scenario, () -> scenario.onActivity(activity -> {
                ((EditText) activity.findViewById(R.id.contacts_phone)).setText(fixture("authUnauthorizedSearch"));
                activity.findViewById(R.id.contacts_search).performClick();
            }));
            scenario.recreate();
            scenario.onActivity(activity -> assertNull(activity.findViewById(R.id.home_navigation)));
        }
    }

    private static void awaitSignedOut(ActivityScenario<MainActivity> scenario, Runnable trigger) throws Exception {
        CountDownLatch signedOut = new CountDownLatch(1);
        FragmentManager.FragmentLifecycleCallbacks listener = new FragmentManager.FragmentLifecycleCallbacks() {
            @Override public void onFragmentViewCreated(@NonNull FragmentManager manager,
                    @NonNull Fragment fragment, @NonNull View view, @Nullable android.os.Bundle saved) {
                if (fragment instanceof com.nexa.chat.feature.auth.AuthFragment) signedOut.countDown();
            }
        };
        scenario.onActivity(activity -> activity.getSupportFragmentManager()
                .registerFragmentLifecycleCallbacks(listener, false));
        try {
            trigger.run();
            assertTrue("Retired session did not return to Auth", signedOut.await(20, TimeUnit.SECONDS));
            scenario.onActivity(activity -> assertNull(activity.currentForegroundHome()));
        } finally {
            scenario.onActivity(activity -> activity.getSupportFragmentManager()
                    .unregisterFragmentLifecycleCallbacks(listener));
        }
    }

    private static void assertSameScope(ActivityScenario<MainActivity> scenario, SessionSnapshot expected) {
        scenario.onActivity(activity -> {
            SessionSnapshot current = activity.currentForegroundHome();
            assertNotNull(current);
            assertEquals(expected.getCurrentUserId(), current.getCurrentUserId());
            assertEquals(expected.getSessionEpoch(), current.getSessionEpoch());
            assertNotNull(activity.findViewById(R.id.home_navigation));
        });
    }

    private static void watch(TextView view, String expected, CountDownLatch reached) {
        view.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (expected.contentEquals(s)) reached.countDown();
            }
            @Override public void afterTextChanged(Editable s) {}
        });
    }

    private static boolean fixtureOrigin() {
        return com.nexa.chat.fixture.DisposableAuthFixture.enabled();
    }

    private static String fixture(String key) {
        String value = com.nexa.chat.fixture.DisposableAuthFixture.argument(key);
        assertNotNull("Missing disposable test argument " + key, value);
        return value;
    }

    private static SessionSnapshot login(ActivityScenario<MainActivity> scenario, String phone,
            String password) throws Exception {
        CountDownLatch mounted = new CountDownLatch(1);
        AtomicReference<SessionSnapshot> snapshot = new AtomicReference<>();
        FragmentManager.FragmentLifecycleCallbacks listener = new FragmentManager.FragmentLifecycleCallbacks() {
            @Override public void onFragmentViewCreated(@NonNull FragmentManager manager,
                    @NonNull Fragment fragment, @NonNull View view, @Nullable android.os.Bundle saved) {
                if (fragment instanceof HomeFragment) {
                    snapshot.set(((MainActivity) fragment.requireActivity()).currentForegroundHome());
                    mounted.countDown();
                }
            }
        };
        scenario.onActivity(activity -> {
            assertNull(activity.currentForegroundHome());
            activity.getSupportFragmentManager().registerFragmentLifecycleCallbacks(listener, false);
            ((EditText) activity.findViewById(R.id.auth_phone)).setText(phone);
            ((EditText) activity.findViewById(R.id.auth_password)).setText(password);
            activity.findViewById(R.id.auth_submit).performClick();
            assertNull(activity.currentForegroundHome());
        });
        try {
            assertTrue("Verified Home was not mounted", mounted.await(20, TimeUnit.SECONDS));
            assertNotNull(snapshot.get());
            assertNotNull(snapshot.get().getCurrentUserId());
            return snapshot.get();
        } finally {
            scenario.onActivity(activity ->
                    activity.getSupportFragmentManager().unregisterFragmentLifecycleCallbacks(listener));
        }
    }
}
