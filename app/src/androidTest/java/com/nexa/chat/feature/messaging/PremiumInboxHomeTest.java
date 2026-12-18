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
