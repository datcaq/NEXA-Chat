package com.nexa.chat.feature.messaging;

import static org.junit.Assert.*;
import android.view.ViewGroup;
import android.widget.ScrollView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.platform.app.InstrumentationRegistry;
import com.nexa.chat.MainActivity;
import com.nexa.chat.ui.MessageColumn;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Test;

public class ReadViewportTest {
    @Test public void offscreenBubbleNeedsItsOwnVisibleDraw() throws Exception {
        var first = new CountDownLatch(1);
        var last = new CountDownLatch(1);
        var scroll = new AtomicReference<ScrollView>();
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(host -> {
                var viewport = new ScrollView(host);
                var column = new MessageColumn(host);
                viewport.addView(column);
                scroll.set(viewport);
                host.addContentView(viewport, new ViewGroup.LayoutParams(-1, 420));
                var top = column.message("First", false, null, null, null);
                column.observeBubble(top, first::countDown);
                for (int i = 0; i < 20; i++) column.note("Spacer");
                var bottom = column.message("Last", false, null, null, null);
                column.observeBubble(bottom, last::countDown);
            });
            assertTrue(first.await(10, TimeUnit.SECONDS));
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            assertEquals(1, last.getCount());
            scenario.onActivity(host -> scroll.get().scrollTo(0, 100000));
            assertTrue(last.await(10, TimeUnit.SECONDS));
        }
    }
}
