package com.nexa.chat.feature.groups;

import static org.junit.Assert.*;

import androidx.arch.core.executor.testing.InstantTaskExecutorRule;
import androidx.lifecycle.SavedStateHandle;
import com.nexa.chat.feature.groups.model.GroupModels.*;
import com.nexa.chat.feature.groups.repository.GroupRepository.Result;
import com.nexa.chat.feature.groups.repository.PeopleDirectory;
import com.nexa.chat.feature.groups.viewmodel.GroupsViewModel;
import com.nexa.chat.feature.groups.viewmodel.GroupsViewModel.Action;
import java.util.*;
import org.junit.*;

public class GroupManagementTest {
  @Rule public InstantTaskExecutorRule executor = new InstantTaskExecutorRule();
  private final UUID actor = UUID.randomUUID(), group = UUID.randomUUID(), session = UUID.randomUUID();
  private final UUID peer = UUID.randomUUID(), peerPeriod = UUID.randomUUID();
  private final UUID contact = UUID.randomUUID();
  private UUID period = UUID.randomUUID(), observedSession = session;
  private String role = "OWNER";
  private int sends, refreshes;
  private UUID operation;
  private boolean denied;
  private final Member other = new Member();
  private GroupsAccountScope scope;
  private GroupsViewModel vm;

  private final GroupsViewModelTest.TestGroups remote = new GroupsViewModelTest.TestGroups() {
    @Override public UUID lifecycleSession() { return session; }
    @Override public void refreshInbox() { refreshes++; }
    @Override public void details(String id, Result<Summary> callback) {
      var value = new Summary();
      value.myRole = role;
      value.conversation = new Conversation();
      value.conversation.id = group.toString();
      value.conversation.title = "Group";
      callback.success(value);
    }
    @Override public void authority(String id, Result<Authority> callback) {
      var value = new Authority();
      value.accountId = actor;
      value.conversationId = group;
      value.sessionId = observedSession;
      value.membershipGeneration = value.membershipPeriodId = period;
      value.status = "ACTIVE";
      value.role = role;
      callback.success(value);
    }
    @Override public void members(String id, int page, Result<Page<Member>> callback) {
      var result = new Page<Member>();
      result.items = List.of(other);
      callback.success(result);
    }
    @Override public void period(String id, String target, Result<Period> callback) {
      assertEquals(peer.toString(), target);
      var value = new Period();
      value.periodId = peerPeriod;
      callback.success(value);
    }
    @Override public void leave(String id, UUID ownerPeriod, Result<Void> callback) {
      sends++;
      assertEquals(period, ownerPeriod);
      callback.success(null);
    }
    @Override public void transfer(String id, UUID key, Transfer payload, Result<Void> callback) {
      assertEquals(peer, payload.targetUserId);
      assertEquals(peerPeriod, payload.targetPeriodId);
      operation = key;
      role = "MEMBER";
      sends++;
      callback.success(null);
    }
    @Override public void remove(String id, UUID user, UUID target, Result<Void> callback) {
      assertEquals(peer, user);
      assertEquals(peerPeriod, target);
      sends++;
      if (denied) callback.failure("HTTP_404"); else callback.success(null);
    }
    @Override public void invite(String id, Invite request, Result<List<Invitation>> callback) {
      assertEquals(List.of(contact), request.inviteeUserIds);
      sends++;
      var invite = new Invitation();
      invite.conversationId = group.toString();
      invite.inviteeUserId = contact.toString();
      invite.status = "PENDING";
      callback.success(List.of(invite));
    }
    @Override public void respond(String id, boolean accept, Result<Invitation> callback) {
      var invitation = new Invitation();
      invitation.id = id;
      invitation.status = "ACCEPTED";
      callback.success(invitation);
    }
  };

  @Before public void setUp() {
    scope = new GroupsAccountScope(actor, UUID.randomUUID(), () -> GroupsAccountScope.Access.ACTIVE, Runnable::run);
    other.userId = peer.toString();
    other.status = "ACTIVE";
    other.role = "MEMBER";
    var directory = new PeopleDirectory() {
      public String currentUserId() { return actor.toString(); }
      public void close() {}
      public void friends(int page, Result<Page<Person>> callback) {
        var people = new Page<Person>();
        people.items = List.of(new Person(peer.toString(), "Peer", true),
            new Person(contact.toString(), "Contact", true));
        callback.success(people);
      }
      public void searchPhone(String q, int page, Result<Page<Person>> callback) { fail(); }
    };
    vm = new GroupsViewModel(new SavedStateHandle(), remote, directory, scope);
  }

  @After public void close() { scope.close(); }

  @Test public void ownerMustTransferBeforeLeavingAndConfirmationIsSingleUse() {
    vm.open(group.toString());
    assertTrue(vm.owner());
    vm.prepareLeave();
    assertNull(vm.approval());
    vm.prepareMember(other, Action.TRANSFER);
    var pending = vm.approval();
    assertEquals(0, sends);
    assertNotNull(pending);
    vm.confirm(pending);
    vm.confirm(pending);
    assertNotNull(operation);
    assertEquals(1, sends);
    assertFalse(vm.owner());
    assertTrue(vm.canLeave());
    vm.prepareMember(other, Action.REMOVE);
    assertNull(vm.approval());
    vm.prepareLeave();
    vm.confirm(vm.approval());
    assertEquals(2, sends);
    assertEquals(2, refreshes);
    assertEquals("groups", vm.screen());
    assertTrue(vm.members.isEmpty());
    assertNull(vm.detail);
  }

  @Test public void switchedAccountAndRejoinedActorCannotReuseApproval() {
    vm.open(group.toString());
    vm.prepareMember(other, Action.REMOVE);
    period = UUID.randomUUID();
    vm.confirm(vm.approval());
    assertEquals(0, sends);
    assertNull(vm.detail);
    assertTrue(vm.members.isEmpty());
    vm.open(group.toString());
    vm.prepareMember(other, Action.TRANSFER);
    var old = vm.approval();
    scope.close();
    vm.confirm(old);
    assertEquals(0, sends);
    assertFalse(vm.owner());
  }

  @Test public void staleSessionAndDeniedTargetConcealDetailAndRetryNeverReplaysRemoval() {
    observedSession = UUID.randomUUID();
    vm.open(group.toString());
    assertNull(vm.detail);
    assertFalse(vm.owner());
    observedSession = session;
    vm.open(group.toString());
    vm.prepareMember(other, Action.REMOVE);
    denied = true;
    vm.confirm(vm.approval());
    assertEquals(1, sends);
    assertNull(vm.detail);
    assertTrue(vm.members.isEmpty());
    vm.retry();
    assertTrue(vm.owner());
    assertEquals(1, sends);
    vm.prepareMember(other, Action.REMOVE);
    vm.cancel(vm.approval());
    vm.confirm(vm.approval());
    assertEquals(1, sends);
  }

  @Test public void invitationsRequireOwnerAndRejoinUsesFreshServerMembershipOnly() {
    vm.open(group.toString());
    assertEquals("Peer", vm.memberName(other));
    vm.show("invite");
    vm.prepareInvite(vm.people.get(0));
    assertNull(vm.approval());
    vm.prepareInvite(vm.people.get(1));
    vm.confirm(vm.approval());
    assertEquals("outgoing", vm.screen());
    assertEquals(1, sends);
    vm.retired();
    role = "MEMBER";
    vm.show("incoming");
    var offered = new Invitation();
    offered.id = UUID.randomUUID().toString();
    offered.status = "PENDING";
    vm.respond(offered, true);
    assertFalse(vm.canLeave());
    period = UUID.randomUUID();
    vm.open(group.toString());
    assertTrue(vm.canLeave());
    vm.show("invite");
    assertEquals("detail", vm.screen());
    assertEquals(1, sends);
  }

  @Test public void foregroundRechecksRoleAndRetiresLeakedConfirmations() {
    vm.open(group.toString());
    vm.prepareMember(other, Action.TRANSFER);
    var old = vm.approval();
    assertNotNull(old);
    role = "MEMBER";
    vm.resumeManagement();
    assertFalse(vm.owner());
    assertTrue(vm.canLeave());
    vm.confirm(old);
    assertEquals(0, sends);
    vm.retired();
    assertNull(vm.detail);
    assertTrue(vm.members.isEmpty());
    assertEquals(peer.toString(), vm.memberName(other));
  }
}
