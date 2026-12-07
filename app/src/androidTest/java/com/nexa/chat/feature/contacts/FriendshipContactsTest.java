package com.nexa.chat.feature.contacts;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.isEnabled;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static org.hamcrest.Matchers.not;
import static org.junit.Assert.*;

import android.view.Choreographer;
import android.view.View;
import android.widget.LinearLayout;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.nexa.chat.MainActivity;
import com.nexa.chat.R;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class FriendshipContactsTest {
    @Test public void acceptDeclineAndRefreshKeepDirectDisabledAndRecreationFailsClosed() throws Exception {
        UUID account = UUID.randomUUID();
        var fragment = new ContactsFragment(
                ContactsRepositoryProvider.create(true, account), account, () -> true, true);
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(activity -> activity.getSupportFragmentManager().beginTransaction()
                    .replace(R.id.main_content, fragment).commitNow());
            await(() -> count(fragment, R.id.contacts_inbox_rows) == 2);
            scenario.onActivity(activity -> {
                assertEquals(1, count(fragment, R.id.contacts_friend_rows));
                LinearLayout row = row(fragment, R.id.contacts_inbox_rows, 0);
                row.getChildAt(3).performClick();
            });
            await(() -> count(fragment, R.id.contacts_inbox_rows) == 1
                    && count(fragment, R.id.contacts_friend_rows) == 2);
            scenario.onActivity(activity -> row(fragment, R.id.contacts_inbox_rows, 0)
                    .getChildAt(4).performClick());
            await(() -> count(fragment, R.id.contacts_inbox_rows) == 0
                    && count(fragment, R.id.contacts_friend_rows) == 2);
            scenario.onActivity(activity -> fragment.requireView()
                    .findViewById(R.id.contacts_friend_refresh).performClick());
            await(() -> count(fragment, R.id.contacts_friend_rows) == 2);
            scenario.onActivity(activity -> row(fragment, R.id.contacts_friend_rows, 1)
                    .getChildAt(2).performClick());
            onView(withId(android.R.id.button1)).check(matches(not(isEnabled())));
            scenario.recreate();
            scenario.onActivity(activity -> {
                LinearLayout friends = activity.findViewById(R.id.contacts_friend_rows);
                assertTrue(friends == null || friends.getChildCount() == 0);
            });
        }
    }

    private static int count(ContactsFragment fragment, int id) {
        View view = fragment.getView();
        return view == null ? -1 : ((LinearLayout) view.findViewById(id)).getChildCount();
    }

    private static LinearLayout row(ContactsFragment fragment, int id, int index) {
        LinearLayout rows = fragment.requireView().findViewById(id);
        return (LinearLayout) rows.getChildAt(index);
    }

    private static void await(BooleanSupplier condition) throws InterruptedException {
        var ready = new CountDownLatch(1);
        var cancelled = new AtomicBoolean();
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            var frames = Choreographer.getInstance();
            frames.postFrameCallback(new Choreographer.FrameCallback() {
                @Override public void doFrame(long frameTimeNanos) {
                    if (cancelled.get()) return;
                    if (condition.getAsBoolean()) ready.countDown();
                    else frames.postFrameCallback(this);
                }
            });
        });
        try {
            assertTrue("Friendship state did not render", ready.await(8, TimeUnit.SECONDS));
        } finally {
            cancelled.set(true);
        }
    }
}
