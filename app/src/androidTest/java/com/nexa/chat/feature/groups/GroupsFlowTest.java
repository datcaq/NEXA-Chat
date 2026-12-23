package com.nexa.chat.feature.groups;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.Espresso.pressBack;
import static androidx.test.espresso.action.ViewActions.*;
import static androidx.test.espresso.assertion.ViewAssertions.*;
import static androidx.test.espresso.matcher.ViewMatchers.*;

import android.graphics.Bitmap;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.nexa.chat.R;
import com.nexa.chat.feature.groups.model.GroupModels.*;
import com.nexa.chat.feature.groups.repository.*;
import com.nexa.chat.feature.groups.ui.GroupsActivity;
import java.io.*;
import java.util.*;
import org.junit.*;
import org.junit.runner.RunWith;

/** Isolated UI fixture only: production adapters are not replaced or shipped in main. */
@RunWith(AndroidJUnit4.class)
public class GroupsFlowTest {
  Fixture groups;
  PeopleDirectory people;
  final UUID userId = UUID.fromString("00000000-0000-0000-0000-000000000001");
  GroupsAccountScope scope;
  java.util.concurrent.atomic.AtomicReference<GroupsAccountScope.Access> access;

  @Before
  public void setup() {
    groups = new Fixture();
    people =
        new PeopleDirectory() {
          public String currentUserId() {
            return userId.toString();
          }

          public void close() {}

          public void friends(int p, GroupRepository.Result<Page<Person>> c) {
            Page<Person> page = new Page<>();
            page.items = List.of(new Person("friend", "An", true));
            c.success(page);
          }

          public void searchPhone(String q, int p, GroupRepository.Result<Page<Person>> c) {
            Page<Person> page = new Page<>();
            page.items = List.of(new Person("phone-user", "Bình", true));
            c.success(page);
          }
        };
    android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
    access = new java.util.concurrent.atomic.AtomicReference<>(GroupsAccountScope.Access.ACTIVE);
    scope =
        new GroupsAccountScope(
            userId,
            UUID.randomUUID(),
            access::get,
            task -> {
              if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) task.run();
              else main.post(task);
            });
    GroupsIntegration.install(new GroupsIntegration.Dependencies(groups, people, null, scope));
  }

  @After
  public void cleanup() throws Exception {
    GroupsIntegration.install(null);
    awaitScopeCleanup();
  }

  private void awaitScopeCleanup() throws Exception {
    Assert.assertTrue(scope.awaitCleanup(5, java.util.concurrent.TimeUnit.SECONDS));
    InstrumentationRegistry.getInstrumentation().waitForIdleSync();
  }

  private java.util.concurrent.CountDownLatch observeDestruction(
      ActivityScenario<GroupsActivity> scenario) {
    java.util.concurrent.CountDownLatch destroyed = new java.util.concurrent.CountDownLatch(1);
    scenario.onActivity(
        activity ->
            activity
                .getLifecycle()
                .addObserver(
                    (androidx.lifecycle.LifecycleEventObserver)
                        (owner, event) -> {
                          if (event == androidx.lifecycle.Lifecycle.Event.ON_DESTROY)
                            destroyed.countDown();
                        }));
    return destroyed;
  }

  private void awaitDestruction(java.util.concurrent.CountDownLatch destroyed) throws Exception {
    Assert.assertTrue(
        "Scope close must actually destroy the old Activity",
        destroyed.await(10, java.util.concurrent.TimeUnit.SECONDS));
    // ON_DESTROY occurs during the main-thread destruction transaction. Let ActivityScenario's
    // lifecycle monitor observe that same transaction, not just the earlier finish() handoff.
    InstrumentationRegistry.getInstrumentation().waitForIdleSync();
  }

  @Test
  public void createFromFriendsAndPhoneThenInspectPending() throws Exception {
    try (ActivityScenario<GroupsActivity> scenario =
        ActivityScenario.launch(GroupsActivity.class)) {
      capture("01-groups-empty");
      onView(withText(R.string.groups_create)).perform(click());
      onView(withId(R.id.groups_name_input))
          .perform(replaceText("NEXA Study"), closeSoftKeyboard());
      onView(withText(R.string.groups_select)).perform(click());
      onView(withId(R.id.groups_phone_input))
          .perform(replaceText("+84912345678"), closeSoftKeyboard());
      onView(withText(R.string.groups_search)).perform(click());
      onView(withText(R.string.groups_select)).perform(click());
      onView(withText(InstrumentationRegistry.getInstrumentation().getTargetContext()
          .getString(R.string.groups_review, 2))).check(matches(isDisplayed()));
      scenario.recreate();
      onView(withId(R.id.groups_name_input)).check(matches(withText("NEXA Study")));
      onView(withText(InstrumentationRegistry.getInstrumentation().getTargetContext()
          .getString(R.string.groups_review, 2))).check(matches(isDisplayed()));
      capture("02-create-selected");
      onView(withText(R.string.groups_submit)).perform(click());
      onView(withId(android.R.id.button1)).perform(click());
      onView(withText("NEXA Study")).check(matches(isDisplayed()));
      capture("03-group-details");
      onView(withText(R.string.groups_pending)).perform(click());
      onView(withSubstring(InstrumentationRegistry.getInstrumentation().getTargetContext()
          .getString(R.string.groups_status_pending))).check(matches(isDisplayed()));
      capture("04-pending-invitations");
      Assert.assertEquals(List.of("friend", "phone-user"), groups.request.inviteeUserIds);
    }
  }

  @Test
  public void openedWhileSuspendedLoadsOnlyAfterSameEpochRecovery() {
    access.set(GroupsAccountScope.Access.SUSPENDED);
    UUID epoch = scope.epoch();
    try (ActivityScenario<GroupsActivity> scenario =
        ActivityScenario.launch(GroupsActivity.class)) {
      onView(withId(R.id.groups_controls)).check(matches(withEffectiveVisibility(Visibility.GONE)));
      Assert.assertEquals(0, groups.listCalls);
      scenario.onActivity(
          activity -> {
            access.set(GroupsAccountScope.Access.ACTIVE);
            scope.sessionChanged();
          });
      onView(withText(R.string.groups_create)).check(matches(isDisplayed()));
      Assert.assertEquals(1, groups.listCalls);
      Assert.assertEquals(epoch, scope.epoch());
      scenario.onActivity(
          activity -> {
            access.set(GroupsAccountScope.Access.SUSPENDED);
            scope.sessionChanged();
          });
      onView(withId(R.id.groups_controls)).check(matches(withEffectiveVisibility(Visibility.GONE)));
      scenario.onActivity(
          activity -> {
            access.set(GroupsAccountScope.Access.ACTIVE);
            scope.sessionChanged();
          });
      onView(withText(R.string.groups_create)).check(matches(isDisplayed()));
      Assert.assertEquals(1, groups.listCalls);
    }
  }

  @Test
  public void activityUnmountDoesNotLogOutOrCloseAccountOwnedRepository() {
    try (ActivityScenario<GroupsActivity> scenario =
        ActivityScenario.launch(GroupsActivity.class)) {
      onView(withText(R.string.groups_create)).check(matches(isDisplayed()));
      scenario.recreate();
      onView(withText(R.string.groups_create)).check(matches(isDisplayed()));
    }
    Assert.assertTrue(scope.isCurrent());
    Assert.assertFalse(groups.closed);
    try (ActivityScenario<GroupsActivity> next = ActivityScenario.launch(GroupsActivity.class)) {
      onView(withText(R.string.groups_create)).check(matches(isDisplayed()));
      Assert.assertFalse(groups.closed);
    }
  }

  @Test
  public void verifiedMemberMustConfirmLeaveBeforeDetailsAndInventoryAreRetired() {
    groups.lifecycle = UUID.randomUUID();
    groups.managementUser = userId;
    groups.groupRows = 1;
    try (ActivityScenario<GroupsActivity> scenario = ActivityScenario.launch(GroupsActivity.class)) {
      onView(withId(R.id.groups_row_action)).perform(click());
      onView(withText(R.string.group_manage_transfer)).check(doesNotExist());
      onView(withText(R.string.group_manage_remove)).check(doesNotExist());
      onView(withText(R.string.group_manage_invite)).check(doesNotExist());
      onView(withText(R.string.group_manage_leave)).perform(scrollTo(), click());
      onView(withId(android.R.id.button2)).perform(click());
      Assert.assertEquals(0, groups.left);
      onView(withText(R.string.group_manage_leave)).perform(scrollTo(), click());
      scenario.recreate();
      // The activity and its restored confirmation dialog are distinct window roots.
      onView(withId(android.R.id.button1))
          .inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog()).perform(click());
      onView(withText(R.string.groups_no_groups)).check(matches(isDisplayed()));
      onView(withText("Study 0")).check(doesNotExist());
      Assert.assertEquals(1, groups.left);
      Assert.assertEquals(1, groups.invalidations);
    }
  }

  @Test
  public void incomingAcceptAndReject() {
    try (ActivityScenario<GroupsActivity> ignored = ActivityScenario.launch(GroupsActivity.class)) {
      onView(withText(R.string.groups_incoming)).perform(click());
      onView(withText(R.string.groups_accept)).perform(click());
      onView(withText(R.string.groups_empty)).check(matches(isDisplayed()));
      onView(withText(R.string.groups_cancel)).perform(click());
      onView(withText(R.string.groups_incoming)).perform(click());
      onView(withText(R.string.groups_reject)).perform(click());
      onView(withText(R.string.groups_empty)).check(matches(isDisplayed()));
    }
  }

  @Test
  public void missingScopeDoesNotInventAuthentication() {
    GroupsIntegration.install(null);
    try (ActivityScenario<GroupsActivity> ignored = ActivityScenario.launch(GroupsActivity.class)) {
      onView(withText(R.string.groups_setup)).check(matches(isDisplayed()));
    }
  }

  @Test
  public void listRetryShowsContentAndBackRestoresScrollAfterDetailRecreation() throws Exception {
    groups.groupRows = 24;
    groups.failList = true;
    try (ActivityScenario<GroupsActivity> scenario =
        ActivityScenario.launch(GroupsActivity.class)) {
      onView(withText(R.string.groups_network_error)).check(matches(isDisplayed()));
      groups.failList = false;
      onView(withText(R.string.groups_retry)).perform(click());
      onView(withSubstring("Study 0")).check(matches(isDisplayed()));

      scenario.onActivity(
          activity -> {
            RecyclerView list = activity.findViewById(R.id.groups_list);
            ((LinearLayoutManager) list.getLayoutManager()).scrollToPositionWithOffset(12, 0);
          });
      onView(withSubstring("Study 12")).check(matches(isDisplayed()));
      capture("05-groups-list-scrolled");
      scenario.onActivity(
          activity -> {
            RecyclerView list = activity.findViewById(R.id.groups_list);
            RecyclerView.ViewHolder row = list.findViewHolderForAdapterPosition(12);
            Assert.assertNotNull(row);
            row.itemView.findViewById(R.id.groups_row_action).performClick();
          });
      onView(withText("Study 12")).check(matches(isDisplayed()));
      onView(withSubstring("member-group-12")).check(matches(isDisplayed()));
      scenario.recreate();
      onView(withText("Study 12")).check(matches(isDisplayed()));
      capture("06-group-detail-member");
      pressBack();
      onView(withSubstring("Study 12")).check(matches(isDisplayed()));
      scenario.onActivity(
          activity -> {
            RecyclerView list = activity.findViewById(R.id.groups_list);
            Assert.assertEquals(
                12, ((LinearLayoutManager) list.getLayoutManager()).findFirstVisibleItemPosition());
          });
      Assert.assertEquals(2, groups.listCalls);
    }
  }

  @Test
  public void failedCreateKeepsDraftAndCanRetry() {
    groups.fail = true;
    try (ActivityScenario<GroupsActivity> ignored = ActivityScenario.launch(GroupsActivity.class)) {
      onView(withText(R.string.groups_create)).perform(click());
      onView(withId(R.id.groups_name_input))
          .perform(replaceText("Retry group"), closeSoftKeyboard());
      onView(withText(R.string.groups_submit)).perform(click());
      onView(withId(android.R.id.button1)).perform(click());
      onView(withId(R.id.groups_name_input)).check(matches(withText("Retry group")));
      onView(withId(R.id.groups_name_input)).check(matches(org.hamcrest.Matchers.not(isEnabled())));
      String key = groups.key;
      groups.fail = false;
      onView(withText(R.string.groups_retry)).perform(click());
      Assert.assertEquals(key, groups.key);
      onView(withText("Retry group")).check(matches(isDisplayed()));
    }
  }

  @Test
  public void logoutFinishesOldGroupsActivityAndClosesRepository() throws Exception {
    try (ActivityScenario<GroupsActivity> scenario =
        ActivityScenario.launch(GroupsActivity.class)) {
      var destroyed = observeDestruction(scenario);
      onView(withText(R.string.groups_create)).perform(click());
      onView(withId(R.id.groups_name_input))
          .perform(replaceText("Private draft"), closeSoftKeyboard());
      scenario.onActivity(activity -> GroupsIntegration.install(null));
      awaitScopeCleanup();
      awaitDestruction(destroyed);
      InstrumentationRegistry.getInstrumentation().waitForIdleSync();
      Assert.assertEquals(androidx.lifecycle.Lifecycle.State.DESTROYED, scenario.getState());
      Assert.assertTrue(groups.closed);
      Assert.assertFalse(scope.isCurrent());
    }
  }

  @Test
  public void lateCreateResponseAfterAccountReplacementCannotReopenOldGroup() throws Exception {
    groups.delay = true;
    try (ActivityScenario<GroupsActivity> scenario =
        ActivityScenario.launch(GroupsActivity.class)) {
      var destroyed = observeDestruction(scenario);
      onView(withText(R.string.groups_create)).perform(click());
      onView(withId(R.id.groups_name_input))
          .perform(replaceText("Private group"), closeSoftKeyboard());
      onView(withText(R.string.groups_submit)).perform(click());
      onView(withId(android.R.id.button1)).perform(click());
      Assert.assertNotNull(groups.pending);
      scenario.onActivity(activity -> GroupsIntegration.install(null));
      awaitScopeCleanup();
      awaitDestruction(destroyed);
      InstrumentationRegistry.getInstrumentation()
          .runOnMainSync(() -> groups.pending.success(groups.created()));
      InstrumentationRegistry.getInstrumentation().waitForIdleSync();
      Assert.assertEquals(androidx.lifecycle.Lifecycle.State.DESTROYED, scenario.getState());
      Assert.assertNull(GroupsIntegration.get());
    }
  }

  @Test
  public void newEpochDoesNotRestoreOldAccountDraftAfterRecreation() throws Exception {
    try (ActivityScenario<GroupsActivity> scenario =
        ActivityScenario.launch(GroupsActivity.class)) {
      onView(withText(R.string.groups_create)).perform(click());
      onView(withId(R.id.groups_name_input))
          .perform(replaceText("Private draft"), closeSoftKeyboard());
      scenario.recreate();
      onView(withId(R.id.groups_name_input)).check(matches(withText("Private draft")));
      scenario.onActivity(activity -> GroupsIntegration.install(null));
      awaitScopeCleanup();
    }
    // A new authenticated scope is a new owner of all Groups dependencies and saved state.
    setup();
    try (ActivityScenario<GroupsActivity> next = ActivityScenario.launch(GroupsActivity.class)) {
      onView(withText(R.string.groups_create)).perform(click());
      onView(withId(R.id.groups_name_input)).check(matches(withText("")));
      onView(withText(InstrumentationRegistry.getInstrumentation().getTargetContext()
          .getString(R.string.groups_review, 0))).check(matches(isDisplayed()));
    }
  }

  @Test
  public void refreshHidesPrivateContentThenRestoresSameEpochDraft() {
    try (ActivityScenario<GroupsActivity> scenario =
        ActivityScenario.launch(GroupsActivity.class)) {
      onView(withText(R.string.groups_create)).perform(click());
      onView(withId(R.id.groups_name_input))
          .perform(replaceText("Keep during refresh"), closeSoftKeyboard());
      onView(withText(R.string.groups_submit)).perform(click());
      // Positive control disambiguates the dialog title from the identically labelled button.
      onView(
              org.hamcrest.Matchers.allOf(
                  withId(androidx.appcompat.R.id.alertTitle),
                  withText(R.string.groups_confirm_title)))
          .check(matches(isDisplayed()));
      scenario.onActivity(
          activity -> {
            access.set(GroupsAccountScope.Access.SUSPENDED);
            scope.sessionChanged();
          });
      onView(withText(R.string.groups_session_checking)).check(matches(isDisplayed()));
      onView(
              org.hamcrest.Matchers.allOf(
                  withId(androidx.appcompat.R.id.alertTitle),
                  withText(R.string.groups_confirm_title)))
          .check(doesNotExist());
      onView(withId(R.id.groups_name_input))
          .check(matches(org.hamcrest.Matchers.not(isDisplayed())));
      Assert.assertFalse(groups.closed);
      scenario.onActivity(
          activity -> {
            access.set(GroupsAccountScope.Access.ACTIVE);
            scope.sessionChanged();
          });
      onView(withId(R.id.groups_name_input)).check(matches(withText("Keep during refresh")));
      Assert.assertTrue(scope.hasAccess());
    }
  }

  private void capture(String name) throws Exception {
    var instrumentation = InstrumentationRegistry.getInstrumentation();
    instrumentation.waitForIdleSync();
    android.os.SystemClock.sleep(500);
    Bitmap bitmap = instrumentation.getUiAutomation().takeScreenshot();
    File dir =
        new File(
            instrumentation.getTargetContext().getExternalFilesDir(null), "group01-screenshots");
    dir.mkdirs();
    try (FileOutputStream out = new FileOutputStream(new File(dir, name + ".png"))) {
      bitmap.compress(Bitmap.CompressFormat.PNG, 100, out);
    }
    bitmap.recycle();
  }

  static class Fixture implements GroupRepository {
    boolean closed;
    int listCalls;
    int groupRows;
    boolean failList;
    UUID lifecycle, managementUser;
    final UUID managementGroup = UUID.randomUUID(), membershipPeriod = UUID.randomUUID();
    int left, invalidations;

    public UUID lifecycleSession() { return lifecycle; }
    public void refreshInbox() { invalidations++; }
    public void authority(String group, Result<Authority> callback) {
      Assert.assertEquals(managementGroup.toString(), group);
      var authority = new Authority();
      authority.accountId = managementUser;
      authority.sessionId = lifecycle;
      authority.conversationId = managementGroup;
      authority.membershipGeneration = authority.membershipPeriodId = membershipPeriod;
      authority.status = "ACTIVE";
      authority.role = "MEMBER";
      callback.success(authority);
    }
    public void leave(String group, UUID period, Result<Void> callback) {
      Assert.assertEquals(managementGroup.toString(), group);
      Assert.assertEquals(membershipPeriod, period);
      left++;
      groupRows = 0;
      callback.success(null);
    }

    public void close() {
      closed = true;
    }

    Create request;
    String key;
    boolean fail;
    boolean delay;
    Result<Created> pending;

    public void groups(int p, Result<Page<Summary>> c) {
      listCalls++;
      if (failList) {
        c.failure("NETWORK_ERROR");
        return;
      }
      Page<Summary> result = new Page<>();
      List<Summary> rows = new ArrayList<>();
      for (int i = 0; i < groupRows; i++) rows.add(summary(i));
      result.items = rows;
      c.success(result);
    }

    private Summary summary(int index) {
      Summary value = new Summary();
      value.conversation = new Conversation();
      value.conversation.id = lifecycle == null ? "group-" + index : managementGroup.toString();
      value.conversation.title = "Study " + index;
      value.myRole = "MEMBER";
      value.memberCount = 1;
      return value;
    }

    public void create(String k, Create r, Result<Created> c) {
      key = k;
      request = r;
      if (delay) {
        pending = c;
        return;
      }
      if (fail) {
        c.failure("NETWORK_ERROR");
        return;
      }
      c.success(created());
    }

    Created created() {
      Created v = new Created();
      v.group = new Summary();
      v.group.conversation = new Conversation();
      v.group.conversation.id = "group-1";
      v.group.conversation.title = request.name;
      v.group.memberCount = 1;
      v.group.myRole = "OWNER";
      return v;
    }

    public void details(String id, Result<Summary> c) {
      if (groupRows == 0) c.failure("HTTP_404");
      else c.success(summary(lifecycle == null ? Integer.parseInt(id.substring("group-".length())) : 0));
    }

    public void members(String id, int p, Result<Page<Member>> c) {
      Page<Member> result = new Page<>();
      Member member = new Member();
      member.userId = lifecycle == null ? "member-" + id : managementUser.toString();
      member.role = "MEMBER";
      member.status = "ACTIVE";
      result.items = List.of(member);
      c.success(result);
    }

    public void outgoing(String id, int p, Result<Page<Invitation>> c) {
      c.success(invitationPage());
    }

    public void invitations(int p, Result<Page<Invitation>> c) {
      c.success(invitationPage());
    }

    public void respond(String id, boolean accept, Result<Invitation> c) {
      Invitation i = new Invitation();
      i.id = id;
      i.status = accept ? "ACCEPTED" : "REJECTED";
      c.success(i);
    }

    Page<Invitation> invitationPage() {
      Page<Invitation> page = new Page<>();
      Invitation i = new Invitation();
      i.id = "invite-1";
      i.conversationId = "group-1";
      i.inviteeUserId = "friend";
      i.status = "PENDING";
      page.items = List.of(i);
      return page;
    }
  }
}
