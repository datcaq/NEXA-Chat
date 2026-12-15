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

public class GroupHostDeviceTest {
    @Test public void groupDetailDeniesAndRotationDoesNotRestoreDialog() {
        var main = new Handler(Looper.getMainLooper());
        var scope = new GroupsAccountScope(UUID.randomUUID(), UUID.randomUUID(),
                () -> GroupsAccountScope.Access.ACTIVE, main::post);
        var nav = new GroupHostNavigator(scope);
        var data = new Directory(scope.userId().toString());
        assertNull(GroupsIntegration.get());
        GroupsIntegration.install(new GroupsIntegration.Dependencies(data, data, nav, scope));
        try (var host = ActivityScenario.launch(GroupsActivity.class)) {
            onView(withText(R.string.groups_detail)).perform(click());
            onView(withText(R.string.groups_chat)).perform(click());
            onView(withText(R.string.group_host_denied)).inRoot(isDialog()).check(matches(isDisplayed()));
            host.recreate();
            onView(withId(R.id.groups_root)).check(matches(isDisplayed()));
            host.onActivity(a -> {
                assertTrue(scope.hasAccess());
                nav.open(a, data.id);
            });
            onView(withText(R.string.group_host_denied)).inRoot(isDialog()).check(matches(isDisplayed()));
            host.onActivity(a -> {
                nav.close();
                nav.close();
                nav.open(a, data.id);
            });
            onView(withId(R.id.groups_root)).check(matches(isDisplayed()));
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(nav::close);
            GroupsIntegration.install(null);
        }
    }

    // Only group list/detail navigation is supplied. Admission uses TV2's public factory.
    private static final class Directory implements GroupRepository, PeopleDirectory {
        final String id = UUID.randomUUID().toString();
        final String user;
        Directory(String user) { this.user = user; }
        public String currentUserId() { return user; }
        public void close() {}
        public void friends(int p, Result<Page<Person>> c) { c.failure("UNAVAILABLE"); }
        public void searchPhone(String q, int p, Result<Page<Person>> c) { c.failure("UNAVAILABLE"); }
        Summary summary() {
            var row = new Summary();
            row.conversation = new Conversation();
            row.conversation.id = id;
            row.conversation.title = "Navigation";
            row.myRole = "MEMBER";
            row.memberCount = 1;
            return row;
        }
        public void groups(int p, Result<Page<Summary>> c) {
            var page = new Page<Summary>();
            page.items = List.of(summary());
            c.success(page);
        }
        public void details(String group, Result<Summary> c) {
            assertEquals(id, group);
            c.success(summary());
        }
        public void create(String k, Create r, Result<Created> c) { c.failure("UNAVAILABLE"); }
        public void members(String id, int p, Result<Page<Member>> c) { c.success(new Page<>()); }
        public void outgoing(String id, int p, Result<Page<Invitation>> c) { c.success(new Page<>()); }
        public void invitations(int p, Result<Page<Invitation>> c) { c.success(new Page<>()); }
        public void respond(String id, boolean accept, Result<Invitation> c) { c.failure("UNAVAILABLE"); }
    }
}
