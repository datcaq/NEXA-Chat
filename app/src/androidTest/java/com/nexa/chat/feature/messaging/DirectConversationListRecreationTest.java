package com.nexa.chat.feature.messaging;

import static org.junit.Assert.*;
import android.view.ViewGroup;
import android.widget.Button;
import androidx.test.core.app.ActivityScenario;
import androidx.test.platform.app.InstrumentationRegistry;
import com.nexa.chat.MainActivity;
import com.nexa.chat.feature.messaging.model.Conversation;
import com.nexa.chat.feature.messaging.model.ConversationType;
import com.nexa.chat.feature.messaging.realtime.DirectConversationListView;
import com.nexa.chat.feature.messaging.repository.ConversationRepository;
import com.nexa.chat.feature.messaging.repository.FakeConversationRepository;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Test;

public class DirectConversationListRecreationTest {
    @Test public void retiredViewIgnoresLateRowsAndRecreatedViewLoadsItsOwnScope() {
        var retired = new CompletableFuture<List<Conversation>>();
        var oldScope = new AtomicBoolean(true);
        var oldView = new AtomicReference<DirectConversationListView>();
        var newView = new AtomicReference<DirectConversationListView>();
        var selected = new AtomicReference<String>();
        var fresh = new FakeConversationRepository("fresh");
        var created = fresh.openDirect("friend").toCompletableFuture().join();
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(host -> {
                var fixture = (ConversationRepository) Proxy.newProxyInstance(
                        ConversationRepository.class.getClassLoader(),
                        new Class<?>[]{ConversationRepository.class},
                        (target, method, args) -> {
                            if ("listConversations".equals(method.getName())) return retired;
                            throw new AssertionError(method.getName());
                        });
                var view = new DirectConversationListView(host, fixture, oldScope::get,
                        row -> fail("Retired scope must never open a chat"));
                host.addContentView(view, new ViewGroup.LayoutParams(-1, -1));
                oldView.set(view);
                view.refresh();
                oldScope.set(false);
                view.close();
            });
            scenario.recreate();
            retired.complete(List.of(new Conversation("old", ConversationType.DIRECT)));
            scenario.onActivity(host -> {
                var view = new DirectConversationListView(host, fresh, () -> true,
                        row -> selected.set(row.getId()));
                host.addContentView(view, new ViewGroup.LayoutParams(-1, -1));
                newView.set(view);
                view.refresh();
            });
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            scenario.onActivity(host -> {
                assertEquals(0, ((ViewGroup) oldView.get().getChildAt(0)).getChildCount());
                var rows = (ViewGroup) newView.get().getChildAt(0);
                assertEquals(1, rows.getChildCount());
                ((Button) rows.getChildAt(0)).performClick();
                assertEquals(created.getId(), selected.get());
                newView.get().close();
            });
        }
    }
}
