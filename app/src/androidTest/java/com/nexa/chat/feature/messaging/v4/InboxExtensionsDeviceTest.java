package com.nexa.chat.feature.messaging.v4;

import android.widget.LinearLayout;
import android.widget.Button;
import androidx.test.core.app.ActivityScenario;
import com.nexa.chat.MainActivity;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.*;
import java.time.Instant;
import java.util.*;
import org.junit.Test;
import static org.junit.Assert.*;
import static java.util.UUID.randomUUID;

public class InboxExtensionsDeviceTest {
    @Test public void archivedFilterUsesOnlyConfirmedSnapshotAndRejectsStaleCallbacks() {
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(activity -> {
                var scope = new Scope(randomUUID(),randomUUID(),randomUUID());
                var state = new PremiumInboxState(scope);
                var row = new Summary(randomUUID(),Type.GROUP,null,null,Instant.EPOCH,"1","2",
                        null,randomUUID(),null,6,"3");
                state.snapshot(scope,"1",Collections.singletonList(row));
                var strip = new LinearLayout(activity);
                var callbacks = new ArrayList<MessagingContractAdapter.Receiver>();
                var source = new MessagingContractAdapter.Source() {
                    public Runnable subscribe(Scope s, MessagingContractAdapter.Receiver receiver) {
                        callbacks.add(receiver);
                        return () -> {};
                    }
                    public boolean submit(MessagingContract.Command command) { fail(); return false; }
                };
                var tools = new InboxExtensions(strip,scope,() -> scope,source,() -> {});
                tools.resume();
                var pending = new MessagingContract.Request(randomUUID(),randomUUID(),
                        scope.account(),1,MessagingContract.Status.PENDING,true);
                callbacks.get(0).snapshot(scope,1,Collections.singletonList(pending),
                        Collections.singletonMap(row.conversationId(),row.membershipPeriod()));
                assertTrue(((Button)strip.getChildAt(0)).getText().toString().endsWith("(1)"));
                assertFalse(tools.includes(state,row));
                assertEquals(Long.valueOf(0),tools.visibleUnreadSubtotal(state));
                assertEquals("3",row.readThrough());
                strip.getChildAt(1).performClick();
                assertTrue(tools.includes(state,row));
                assertEquals(Integer.valueOf(6),row.unreadCount());
                tools.pause();
                assertNull(tools.visibleUnreadSubtotal(state));
                tools.resume();
                callbacks.get(0).snapshot(scope,2,Collections.singletonList(pending),Collections.emptyMap());
                assertFalse(((Button)strip.getChildAt(0)).getText().toString().endsWith("(1)"));
                tools.close();
                assertFalse(tools.includes(state,row));
            });
        }
    }

    @Test public void archiveLoadingRetryAndBadgesUseOnlyCurrentConfirmedMembership() {
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(activity -> {
                var scope = new Scope(randomUUID(), randomUUID(), randomUUID());
                var inbox = new PremiumInboxState(scope);
                var direct = new Summary(randomUUID(), Type.DIRECT, null, null, Instant.EPOCH, "1", "1",
                        randomUUID(), null, null, 5, "3");
                var group = new Summary(randomUUID(), Type.GROUP, null, null, Instant.EPOCH, "1", "1",
                        null, randomUUID(), null, 2, "7");
                inbox.snapshot(scope, "7", Arrays.asList(direct, group));
                var strip = new LinearLayout(activity);
                var unread = new Button(activity);
                var callbacks = new ArrayList<MessagingContractAdapter.Receiver>();
                var source = new MessagingContractAdapter.Source() {
                    public Runnable subscribe(Scope owner, MessagingContractAdapter.Receiver receiver) {
                        callbacks.add(receiver);
                        return () -> {};
                    }
                    public boolean submit(MessagingContract.Command command) { fail(); return false; }
                };
                var ui = new InboxExtensions(strip, scope, () -> scope, source, true, false, () -> {});
                ui.resume();
                assertTrue(ui.loading());
                assertFalse(ui.includes(inbox, direct));
                callbacks.get(0).failed();
                assertTrue(ui.loadFailed());
                var archived = (Button) strip.getChildAt(1);
                archived.performClick();
                assertTrue(ui.loading());
                callbacks.get(0).snapshot(scope, 9, Collections.emptyList(), Collections.emptyMap());
                assertTrue(ui.loading());
                callbacks.get(1).snapshot(scope, 1, Collections.emptyList(),
                        Collections.singletonMap(group.conversationId(), group.membershipPeriod()));
                assertFalse(ui.loading());
                ui.updateBadges(inbox, unread);
                assertEquals(activity.getString(com.nexa.chat.R.string.p1_archive_badge,
                        activity.getString(com.nexa.chat.R.string.inbox_unread), 5L), unread.getText().toString());
                assertEquals(activity.getString(com.nexa.chat.R.string.p1_archive_badge,
                        activity.getString(com.nexa.chat.R.string.v4_archived), 2L), archived.getText().toString());
                assertTrue(ui.includes(inbox, direct));
                assertFalse(ui.includes(inbox, group));
                archived.performClick();
                assertTrue(ui.archived());
                assertTrue(ui.includes(inbox, group));
                assertFalse(ui.includes(inbox, direct));
                callbacks.get(1).snapshot(scope, 2, Collections.emptyList(), Collections.emptyMap());
                ui.updateBadges(inbox, unread);
                assertFalse(ui.includes(inbox, group));
                assertEquals(activity.getString(com.nexa.chat.R.string.p1_archive_badge,
                        activity.getString(com.nexa.chat.R.string.inbox_unread), 7L), unread.getText().toString());
                assertEquals("7", group.readThrough());
                ui.close();
            });
        }
    }
}
