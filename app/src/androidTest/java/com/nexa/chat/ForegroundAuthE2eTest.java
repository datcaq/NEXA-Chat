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
    @Test public void accountSwitchAndRecreationUseServerVerifiedScopes() throws Exception {
        // The fixture accepts loopback or an explicitly selected disposable HTTPS origin.
        Assume.assumeTrue(fixtureOrigin());
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            SessionSnapshot accountA = login(scenario, fixture("authPhoneA"), fixture("authPasswordA"));
            onView(withId(R.id.home_tab_profile)).perform(click());
            for (int rotation = 0; rotation < 2; rotation++) {
                scenario.recreate();
                assertSameScope(scenario, accountA);
                scenario.onActivity(activity ->
                        assertEquals(View.VISIBLE, activity.findViewById(R.id.home_panel_profile).getVisibility()));
            }
            onView(withText(R.string.auth_logout)).perform(click());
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

            scenario.recreate();
            assertSameScope(scenario, accountB);
            scenario.onActivity(activity ->
                    assertEquals(View.VISIBLE, activity.findViewById(R.id.home_panel_messages).getVisibility()));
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

            onView(withText(R.string.auth_logout)).perform(click());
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
            awaitSignedOut(scenario, () -> {});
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
