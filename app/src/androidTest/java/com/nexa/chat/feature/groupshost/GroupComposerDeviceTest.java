package com.nexa.chat.feature.groupshost;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.ViewMatchers.*;
import static org.junit.Assert.*;

import android.os.Handler;
import android.os.Looper;
import androidx.test.core.app.ActivityScenario;
import androidx.test.platform.app.InstrumentationRegistry;
import com.nexa.chat.R;
import com.nexa.chat.feature.groups.GroupsAccountScope;
import com.nexa.chat.feature.groups.GroupsIntegration;
import com.nexa.chat.feature.groups.model.GroupModels.*;
import com.nexa.chat.feature.groups.repository.GroupRepository;
import com.nexa.chat.feature.groups.repository.PeopleDirectory;
import com.nexa.chat.feature.groups.ui.GroupsActivity;
import java.util.List;
import java.util.UUID;
import org.junit.Test;

import static androidx.test.espresso.action.ViewActions.replaceText;
import static androidx.test.espresso.action.ViewActions.closeSoftKeyboard;
import static org.hamcrest.Matchers.not;
import com.nexa.chat.feature.messaging.realtime.ComposerTransportFixture;
import com.nexa.chat.BuildConfig;

public class GroupComposerDeviceTest {
    private ComposerTransportFixture fixture;
    @Test public void draftThenOneSendAndRetirement() { exercise(false, false); }
    @Test public void socketRefusalClearsComposer() { exercise(true, false); }

    @Test public void logoutWhilePendingFencesLateSocket() { exercise(false, true); }

    private void exercise(boolean fail, boolean logout) {
        org.junit.Assume.assumeTrue(BuildConfig.STAGE_GROUP && !BuildConfig.STAGE_MEDIA
                && !BuildConfig.STAGE_DIRECT_RETIREMENT);
        var scope = new GroupsAccountScope(UUID.randomUUID(), UUID.randomUUID(),
                () -> GroupsAccountScope.Access.ACTIVE, new Handler(Looper.getMainLooper())::post);
        var data = new GroupHostDeviceTest.Directory(scope.userId().toString());
        var nav = new GroupHostNavigator(scope, id -> {
            fixture = new ComposerTransportFixture(scope, id);
            return fixture.host;
        });
        assertNull(GroupsIntegration.get());
        GroupsIntegration.install(new GroupsIntegration.Dependencies(data, data, nav, scope));
        try (var host = ActivityScenario.launch(GroupsActivity.class)) {
            onView(withText(R.string.groups_detail)).perform(click());
            onView(withText(R.string.groups_chat)).perform(click());
            host.onActivity(a -> { fixture.ready(); fixture.subscribed(); });
            onView(withText(R.string.group_host_send)).inRoot(isDialog()).check(matches(not(isDisplayed())));
            host.onActivity(a -> fixture.reconcile());
            onView(withHint(R.string.group_host_input)).inRoot(isDialog()).perform(replaceText("hello"), closeSoftKeyboard());
            if (!fail && !logout) {
                host.recreate();
                host.onActivity(a -> {
                    nav.open(a, data.id);
                    fixture.ready();
                    fixture.subscribed();
                    fixture.reconcile();
                });
                onView(withText(R.string.group_host_restore)).inRoot(isDialog()).perform(click());
                onView(withHint(R.string.group_host_input)).inRoot(isDialog()).check(matches(withText("hello")));
            }
            host.onActivity(a -> fixture.fail = fail);
            onView(withText(R.string.group_host_send)).inRoot(isDialog()).perform(click());
            if (fail) {
                onView(withText(R.string.group_host_unconfirmed)).inRoot(isDialog()).check(matches(isDisplayed()));
                assertTrue(fixture.writes.isEmpty());
            } else {
                onView(withText(R.string.group_host_send)).inRoot(isDialog()).check(matches(not(isEnabled())));
                host.onActivity(a -> {
                    assertEquals(1, fixture.writes.size());
                    var payload = com.google.gson.JsonParser.parseString(fixture.writes.get(0))
                            .getAsJsonObject().getAsJsonObject("payload");
                    assertEquals("hello", payload.get("body").getAsString());
                    if (logout) scope.close();
                    fixture.retire();
                    assertEquals(1, fixture.writes.size());
                });
            }
            if (logout) {
                assertFalse(scope.hasAccess());
                // Scope close enqueues terminal UI handoffs on a separate cleanup lane.
                try {
                    assertTrue(scope.awaitCleanup(10, java.util.concurrent.TimeUnit.SECONDS));
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(interrupted);
                }
                InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
                    assertFalse(nav.hasWindow());
                    assertEquals(1, fixture.writes.size());
                });
            } else {
                onView(withText(R.string.group_host_send)).inRoot(isDialog()).check(matches(not(isDisplayed())));
            }
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(nav::close);
            GroupsIntegration.install(null);
        }
    }
}
