package com.nexa.chat.feature.messaging;

import static org.junit.Assert.*;

import android.view.ViewGroup;
import android.widget.Button;
import androidx.lifecycle.Lifecycle;
import androidx.test.core.app.ActivityScenario;
import com.nexa.chat.MainActivity;
import com.nexa.chat.R;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Scope;
import com.nexa.chat.feature.messaging.realtime.DirectConversationListView;
import com.nexa.chat.feature.messaging.repository.FakeConversationRepository;
import com.nexa.chat.ui.InboxRow;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.junit.Test;

public class PremiumInboxHomeTest {
    @Test public void committedVisiblePrefixRefetchesBadgeForBothLineages() throws Exception {
        for (boolean group : new boolean[]{false, true}) {
            var scope = new Scope(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
            UUID id = UUID.randomUUID(), lineage = UUID.randomUUID(), message = UUID.randomUUID();
            String item = "{\"conversationId\":\"" + id + "\",\"type\":\"" + (group ? "GROUP" : "DIRECT")
                    + "\",\"title\":null,\"avatarRef\":null,\"visibleUpdatedAt\":\"2026-12-18T00:00:00Z\","
                    + "\"revision\":\"7\",\"visibilityRevision\":\"8\","
                    + (group ? "\"directAuthorityId\":null,\"membershipPeriod\":\"" + lineage + "\""
                            : "\"membershipPeriod\":null,\"directAuthorityId\":\"" + lineage + "\"")
                    + ",\"lastVisibleMessage\":null,";
            var writes = new java.util.concurrent.atomic.AtomicInteger();
            var client = new OkHttpClient.Builder().addInterceptor(chain -> {
                String path = chain.request().url().encodedPath();
                String json;
                if (path.equals("/api/v1/capabilities")) {
                    json = "{\"capabilities\":{\"inbox.v1\":true,\"read-cursor.v1\":true}}";
                } else if (path.equals("/api/v1/inbox")) {
                    json = "{\"snapshotRevision\":\"42\",\"items\":[" + item
                            + (writes.get() == 0 ? "\"unreadCount\":1,\"readThrough\":null"
                                    : "\"unreadCount\":0,\"readThrough\":\"7\"") + "}],\"nextCursor\":null}";
                } else if (path.equals("/api/v1/" + (group ? "groups/" : "conversations/") + id + "/read-cursor")
                        && chain.request().method().equals("PUT")) {
                    writes.incrementAndGet();
                    json = "{\"throughMessageId\":\"" + message + "\",\"serverSequence\":\"7\","
                            + "\"visibilityRevision\":\"8\",\"revision\":\"1\"}";
                } else throw new java.io.IOException();
                return new Response.Builder().protocol(Protocol.HTTP_1_1).request(chain.request())
                        .code(200).message("fixture").body(ResponseBody.create(json, null)).build();
            }).build();
            var rendered = new java.util.concurrent.LinkedBlockingQueue<Button>();
            var view = new AtomicReference<DirectConversationListView>();
            try (var scenario = ActivityScenario.launch(MainActivity.class)) {
                scenario.onActivity(host -> {
                    var list = new DirectConversationListView(host, new FakeConversationRepository("owner"),
                            () -> true, ignored -> fail());
                    view.set(list);
                    host.addContentView(list.withSearch(), new ViewGroup.LayoutParams(-1, -1));
                    ((ViewGroup) list.getChildAt(0)).setOnHierarchyChangeListener(new ViewGroup.OnHierarchyChangeListener() {
                        @Override public void onChildViewAdded(android.view.View p, android.view.View child) {
                            if (child instanceof InboxRow) rendered.add((Button) child);
                        }
                        @Override public void onChildViewRemoved(android.view.View p, android.view.View child) {}
                    });
                    list.connect(host, client, HttpUrl.get("https://example.invalid"), scope,
                            () -> scope, (conversation, period) -> fail());
                });
                var before = rendered.poll(10, TimeUnit.SECONDS);
                assertNotNull(before);
                scenario.onActivity(host -> {
                    assertTrue(before.getContentDescription().toString().contains(host.getString(R.string.inbox_unread_number, 1)));
                    var cursor = view.get().readerFor(id, lineage);
                    assertNotNull(cursor);
                    view.get().invalidateSnapshot();
                    cursor.history(id, lineage, group ? "8" : null, java.util.Collections.singletonMap(7L, message));
                    assertEquals(0, writes.get());
                    var column = new com.nexa.chat.ui.MessageColumn(host);
                    host.addContentView(column, new ViewGroup.LayoutParams(-1, -2));
                    var bubble = column.message("Visible", false, null, null, null);
                    column.observeBubble(bubble, () -> cursor.visible(message));
                });
                var after = rendered.poll(10, TimeUnit.SECONDS);
                assertNotNull(after);
                scenario.onActivity(host -> {
                    assertEquals(1, writes.get());
                    assertFalse(after.getContentDescription().toString().contains(host.getString(R.string.inbox_unread_number, 1)));
                });
            }
        }
    }

    @Test public void snapshotBindsOnMainAndPauseScrubsOldButton() throws Exception {
        var scope = new Scope(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        UUID group = UUID.randomUUID();
        String page = "{\"snapshotRevision\":\"42\",\"nextCursor\":null,\"items\":[{"
                + "\"conversationId\":\"" + group + "\",\"type\":\"GROUP\",\"title\":null,"
                + "\"avatarRef\":null,\"visibleUpdatedAt\":\"2026-12-18T00:00:00Z\","
                + "\"revision\":\"7\",\"visibilityRevision\":\"8\",\"directAuthorityId\":null,"
                + "\"membershipPeriod\":\"" + UUID.randomUUID() + "\",\"lastVisibleMessage\":null,"
                + "\"unreadCount\":null,\"readThrough\":null}]}";
        var client = new OkHttpClient.Builder().addInterceptor(chain -> {
            String path = chain.request().url().encodedPath();
            String json = path.equals("/api/v1/capabilities") ? "{\"capabilities\":{\"inbox.v1\":true}}" : page;
            return new Response.Builder().protocol(Protocol.HTTP_1_1).request(chain.request())
                    .code(200).message("fixture").body(ResponseBody.create(json, null)).build();
        }).build();
        var rendered = new CompletableFuture<Button>();
        var selected = new AtomicReference<UUID>();
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(host -> {
                var list = new DirectConversationListView(host, new FakeConversationRepository("owner"),
                        () -> true, ignored -> fail());
                host.addContentView(list.withSearch(), new ViewGroup.LayoutParams(-1, -1));
                var rows = (ViewGroup) list.getChildAt(0);
                rows.setOnHierarchyChangeListener(new ViewGroup.OnHierarchyChangeListener() {
                    @Override public void onChildViewAdded(android.view.View parent, android.view.View child) {
                        if (child instanceof InboxRow) rendered.complete((Button) child);
                    }
                    @Override public void onChildViewRemoved(android.view.View parent, android.view.View child) {}
                });
                list.connect(host, client, HttpUrl.get("https://example.invalid"), scope,
                        () -> scope, (id, period) -> selected.set(id));
            });
            Button row = rendered.get(10, TimeUnit.SECONDS);
            scenario.onActivity(host -> {
                assertTrue(row.getText().toString().startsWith(host.getString(R.string.projection_group)));
                row.performClick();
                assertEquals(group, selected.getAndSet(null));
            });
            scenario.moveToState(Lifecycle.State.STARTED);
            scenario.onActivity(host -> {
                assertNull(row.getParent());
                assertNull(row.getContentDescription());
                assertNull(row.getTag());
                assertEquals("", row.getText().toString());
                row.performClick();
                assertNull(selected.get());
            });
        }
    }
}
