package com.nexa.chat.feature.home;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayingAtLeast;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.isCompletelyDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.isDescendantOfA;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.withEffectiveVisibility;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static org.hamcrest.Matchers.allOf;
import static org.junit.Assert.assertTrue;

import android.app.Instrumentation;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.view.MotionEvent;
import android.view.View;
import androidx.test.espresso.UiController;
import androidx.test.espresso.ViewAction;

import androidx.appcompat.app.ActionBar;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.test.core.app.ActivityScenario;
import androidx.test.espresso.matcher.ViewMatchers.Visibility;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.nexa.chat.MainActivity;
import com.nexa.chat.R;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;

import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public final class HomeFragmentTest {
    @Test public void unreadMenuReturnsToMessagesWithSingleFilterSelection() {
        var selected = new java.util.concurrent.atomic.AtomicInteger();
        try (var host = ActivityScenario.launch(MainActivity.class)) {
            host.onActivity(activity -> {
                var home = new HomeFragment();
                home.bindUnread(selected::incrementAndGet);
                activity.getSupportFragmentManager().beginTransaction()
                        .replace(R.id.main_content,home).commitNow();
            });
            onView(withId(R.id.home_tab_menu)).perform(homeTap());
            onView(withText(R.string.inbox_unread)).perform(homeTap());
            assertTab(R.id.home_panel_messages,R.string.home_messages);
            org.junit.Assert.assertEquals(1,selected.get());
        }
    }

    @Test
    public void allTabsShowTheirOwnUnavailablePanel() throws IOException {
        try (ActivityScenario<MainActivity> host = launchHost()) {
            assertTab(R.id.home_panel_messages, R.string.home_messages);
            capture("01-messages");
            onView(withId(R.id.home_tab_contacts)).perform(homeTap());
            assertTab(R.id.home_panel_contacts, R.string.home_contacts);
            capture("02-contacts");
            onView(withId(R.id.home_tab_menu)).perform(homeTap());
            onView(withId(R.id.home_tab_groups)).perform(homeTap());
            assertTab(R.id.home_panel_groups, R.string.home_groups);
            capture("03-groups");
            onView(withId(R.id.home_tab_menu)).perform(homeTap());
            onView(withId(R.id.home_tab_profile)).perform(homeTap());
            assertTab(R.id.home_panel_profile, R.string.home_profile);
            capture("04-profile");
        }
    }

    @Test
    public void selectedTabSurvivesActivityRecreation() {
        try (ActivityScenario<MainActivity> host = launchHost()) {
            onView(withId(R.id.home_tab_menu)).perform(homeTap());
            onView(withId(R.id.home_tab_groups)).perform(homeTap());
            host.recreate();
            host.onActivity(HomeFragmentTest::configureHost);
            assertTab(R.id.home_panel_groups, R.string.home_groups);
            onView(withId(R.id.home_panel_messages))
                    .check(matches(withEffectiveVisibility(Visibility.GONE)));
        }
    }

    @Test
    public void scopedModuleEntriesAppearInTheirOwnTabs() {
        var opens = new java.util.concurrent.atomic.AtomicInteger();
        try (ActivityScenario<MainActivity> host = ActivityScenario.launch(MainActivity.class)) {
            host.onActivity(activity -> {
                configureHost(activity);
                var messages = new android.widget.TextView(activity);
                messages.setText("DIRECT composition probe");
                activity.getSupportFragmentManager().beginTransaction()
                        .replace(R.id.main_content,
                                new HomeFragment(null, null, messages, opens::incrementAndGet))
                        .commitNow();
            });
            onView(allOf(withText("DIRECT composition probe"),
                    isDescendantOfA(withId(R.id.home_panel_messages)))).check(matches(isDisplayed()));
            onView(withId(R.id.home_tab_menu)).perform(homeTap());
            onView(withId(R.id.home_tab_groups)).perform(homeTap());
            org.junit.Assert.assertEquals(1, opens.get());
            onView(withId(R.id.home_tab_contacts)).perform(homeTap());
            assertTab(R.id.home_panel_contacts, R.string.home_contacts);
            onView(withId(R.id.home_tab_menu)).perform(homeTap());
            onView(withId(R.id.home_tab_profile)).perform(homeTap());
            assertTab(R.id.home_panel_profile, R.string.home_profile);
        }
    }

    @Test public void rotationKeepsMountedHomeAndSelectedMenu() throws Exception {
        var automation = InstrumentationRegistry.getInstrumentation().getUiAutomation();
        try (var host = launchHost()) {
            var original = new java.util.concurrent.atomic.AtomicReference<MainActivity>();
            host.onActivity(original::set);
            onView(withId(R.id.home_tab_menu)).perform(homeTap());
            try {
                for (int turn : new int[]{android.app.UiAutomation.ROTATION_FREEZE_90,
                        android.app.UiAutomation.ROTATION_FREEZE_0}) {
                    int expected = turn == android.app.UiAutomation.ROTATION_FREEZE_90
                            ? Configuration.ORIENTATION_LANDSCAPE : Configuration.ORIENTATION_PORTRAIT;
                    var changed = new java.util.concurrent.CountDownLatch(1);
                    host.onActivity(a -> a.findViewById(R.id.home_panel_menu).addOnLayoutChangeListener(
                            (v,l,t,r,b,ol,ot,or,ob) -> {
                                if (v.getResources().getConfiguration().orientation == expected)
                                    changed.countDown();
                            }));
                    assertTrue(automation.setRotation(turn));
                    assertTrue(changed.await(15, java.util.concurrent.TimeUnit.SECONDS));
                    host.onActivity(a -> org.junit.Assert.assertSame(original.get(), a));
                    onView(withId(R.id.home_panel_menu)).check(matches(isDisplayed()));
                    onView(withId(R.id.home_tab_menu)).check(matches(isCompletelyDisplayed()));
                }
            } finally {
                automation.setRotation(android.app.UiAutomation.ROTATION_UNFREEZE);
            }
        }
    }

    @Test public void menuRequiresExplicitLogoutConfirmation() {
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        try (var host = ActivityScenario.launch(MainActivity.class)) {
            host.onActivity(activity -> {
                configureHost(activity);
                var home = new HomeFragment();
                home.bindMenu(calls::incrementAndGet, null);
                activity.getSupportFragmentManager().beginTransaction()
                        .replace(R.id.main_content, home).commitNow();
                com.google.android.material.bottomnavigation.BottomNavigationView nav =
                        activity.findViewById(R.id.home_navigation);
                org.junit.Assert.assertEquals(3, nav.getMenu().size());
            });
            onView(withId(R.id.home_tab_menu)).perform(homeTap());
            for (int button : new int[]{android.R.id.button2, android.R.id.button1}) {
                onView(withId(R.id.menu_logout)).perform(
                        androidx.test.espresso.action.ViewActions.scrollTo(), homeTap());
                onView(withText(R.string.nav_confirm))
                        .inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog())
                        .check(matches(isDisplayed()));
                org.junit.Assert.assertEquals(0, calls.get());
                onView(withId(button)).inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog())
                        .perform(androidx.test.espresso.action.ViewActions.click());
            }
            org.junit.Assert.assertEquals(1, calls.get());
        }
    }

    // Dispatch one gesture in a single UI turn. Espresso's separate injections can
    // turn a tap into a tooltip long-press. Keep window hit testing and posted clicks.
    private static ViewAction homeTap() {
        return new ViewAction() {
            @Override public org.hamcrest.Matcher<View> getConstraints() {
                return allOf(isDisplayingAtLeast(90), androidx.test.espresso.matcher.ViewMatchers.isEnabled());
            }

            @Override public String getDescription() {
                return "tap through the focused Home window";
            }

            @Override public void perform(UiController ui, View target) {
                ui.loopMainThreadUntilIdle();
                assertTrue(target.isAttachedToWindow() && target.hasWindowFocus());
                var fragment = androidx.fragment.app.FragmentManager.findFragment(target);
                assertTrue(fragment instanceof HomeFragment && fragment.isResumed());
                var activity = fragment.requireActivity();
                int[] pos = new int[2];
                target.getLocationInWindow(pos);
                float x = pos[0] + target.getWidth() / 2f;
                float y = pos[1] + target.getHeight() / 2f;
                long down = android.os.SystemClock.uptimeMillis();
                for (int action : new int[] {MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP}) {
                    MotionEvent event = MotionEvent.obtain(down, android.os.SystemClock.uptimeMillis(),
                            action, x, y, 0);
                    try {
                        event.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
                        assertTrue(activity.dispatchTouchEvent(event));
                    } finally {
                        event.recycle();
                    }
                }
                // A ScrollView delays pressed-state dispatch. Drain its posted click before
                // Espresso chooses a root for the next assertion or checks the callback count.
                ui.loopMainThreadForAtLeast(android.view.ViewConfiguration.getPressedStateDuration());
                ui.loopMainThreadUntilIdle();
            }
        };
    }

    // Mount only the test Home in the launcher's fragment container.
    @Test public void inboxDefersHiddenChildrenAndMenuReusesThem() {
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(activity -> {
                configureHost(activity);
                var contacts = new androidx.fragment.app.Fragment(android.R.layout.simple_list_item_1);
                var profile = new androidx.fragment.app.Fragment(android.R.layout.simple_list_item_1);
                var home = new HomeFragment(contacts, profile, null);
                activity.getSupportFragmentManager().beginTransaction()
                        .replace(R.id.main_content, home).commitNow();
                assertTrue(!contacts.isAdded() && !profile.isAdded());
                com.google.android.material.bottomnavigation.BottomNavigationView nav =
                        activity.findViewById(R.id.home_navigation);
                nav.setSelectedItemId(R.id.home_tab_contacts);
                assertTrue(contacts.isAdded() && !profile.isAdded());
                var original = contacts.requireView();
                nav.setSelectedItemId(R.id.home_tab_menu);
                assertTrue(profile.isAdded() && original == contacts.requireView());
                nav.setSelectedItemId(R.id.home_tab_messages);
                nav.setSelectedItemId(R.id.home_tab_contacts);
                assertTrue(original == contacts.requireView());
            });
        }
    }

    private static ActivityScenario<MainActivity> launchHost() {
        ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class);
        scenario.onActivity(activity -> {
            configureHost(activity);
            activity.getSupportFragmentManager()
                    .beginTransaction()
                    .replace(R.id.main_content, new HomeFragment(), "home-test")
                    .commitNow();
        });
        return scenario;
    }

    private static void configureHost(MainActivity activity) {
        ActionBar actionBar = activity.getSupportActionBar();
        if (actionBar != null) {
            actionBar.hide();
        }

        View content = activity.findViewById(android.R.id.content);
        content.setBackgroundColor(activity.getColor(R.color.home_background));
        WindowCompat.setDecorFitsSystemWindows(activity.getWindow(), false);
        ViewCompat.setOnApplyWindowInsetsListener(content, (view, windowInsets) -> {
            Insets bars = windowInsets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return WindowInsetsCompat.CONSUMED;
        });
        ViewCompat.requestApplyInsets(content);

        boolean isDark = (activity.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        WindowInsetsControllerCompat controller =
                WindowCompat.getInsetsController(activity.getWindow(), content);
        controller.setAppearanceLightStatusBars(!isDark);
        controller.setAppearanceLightNavigationBars(!isDark);
    }

    private static void assertTab(int panelId, int titleId) {
        onView(withId(panelId)).check(matches(isDisplayed()));
        onView(withId(R.id.home_tab_title))
                .check(matches(allOf(withText(titleId), isCompletelyDisplayed())));
        onView(allOf(withText(R.string.home_unavailable), isDescendantOfA(withId(panelId))))
                .check(matches(isDisplayed()));
    }

    private static void capture(String name) throws IOException {
        Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        instrumentation.waitForIdleSync();
        File directory = instrumentation.getTargetContext().getExternalFilesDir("core-02");
        if (directory == null || (!directory.isDirectory() && !directory.mkdirs())) {
            throw new IOException("CORE-02 screenshot directory unavailable");
        }

        Bitmap screenshot = instrumentation.getUiAutomation().takeScreenshot();
        try (FileOutputStream stream = new FileOutputStream(new File(directory, name + ".png"))) {
            assertTrue(screenshot.compress(Bitmap.CompressFormat.PNG, 100, stream));
        } finally {
            screenshot.recycle();
        }
    }
}
