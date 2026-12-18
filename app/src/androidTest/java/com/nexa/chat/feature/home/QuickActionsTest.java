package com.nexa.chat.feature.home;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.matcher.ViewMatchers.*;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static org.junit.Assert.assertEquals;

import androidx.fragment.app.Fragment;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import com.nexa.chat.MainActivity;
import com.nexa.chat.R;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class QuickActionsTest {
    @Test public void retiredScopeCannotCreateGroupFromAlreadyOpenDialog() {
        var current = new AtomicBoolean(true);
        var count = new AtomicInteger();
        try (var host = ActivityScenario.launch(MainActivity.class)) {
            host.onActivity(activity -> {
                var home = new HomeFragment(new Fragment());
                home.bindQuickActions(current::get);
                home.bindMenu(null, count::incrementAndGet);
                activity.getSupportFragmentManager().beginTransaction()
                        .replace(R.id.main_content, home).commitNow();
            });
            onView(withId(R.id.quick_plus)).perform(click());
            onView(withText(R.string.quick_group)).check(matches(isDisplayed()));
            current.set(false);
            onView(withText(R.string.quick_group)).perform(click());
            assertEquals(0, count.get());
            current.set(true);
            onView(withId(R.id.quick_plus)).perform(click());
            onView(withText(R.string.quick_group)).perform(click());
            assertEquals(1, count.get());
        }
    }
}
