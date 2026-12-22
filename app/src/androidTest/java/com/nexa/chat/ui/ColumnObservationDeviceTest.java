package com.nexa.chat.ui;

import android.widget.*;
import androidx.test.core.app.ActivityScenario;
import com.nexa.chat.MainActivity;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.junit.Test;
import static org.junit.Assert.*;

/** Viewport tests only. No message, coordinates, session or read transport supplied. */
public final class ColumnObservationDeviceTest {
    @Test public void replacementAndTwoVisibleAnchors() throws Exception {
        try (var scene=ActivityScenario.launch(MainActivity.class)) {
            var ready=new CountDownLatch(2);
            var stale=new AtomicInteger();
            var calls=new AtomicInteger();
            scene.onActivity(host->{
                var column=new MessageColumn(host);
                host.setContentView(column);
                var retired=new TextView(host);
                column.addView(retired,200,100);
                column.observeBubble(retired,stale::incrementAndGet);
                column.reset();
                for(int index=0;index<2;index++){
                    var anchor=new TextView(host);
                    column.addView(anchor,200,100);
                    column.observeBubble(anchor,stale::incrementAndGet);
                    column.observeBubble(anchor,()->{calls.incrementAndGet();ready.countDown();});
                }
            });
            assertTrue(ready.await(8,TimeUnit.SECONDS));
            scene.onActivity(host->{assertEquals(2,calls.get());assertEquals(0,stale.get());});
        }
    }
    @Test public void scrollIntoViewportOnce() throws Exception {
        try(var scene=ActivityScenario.launch(MainActivity.class)){
            var ready=new CountDownLatch(1);
            var calls=new AtomicInteger();
            var scroll=new AtomicReference<ScrollView>();
            var top=new CountDownLatch(1);
            scene.onActivity(host->{
                var column=new MessageColumn(host);
                var container=new ScrollView(host);
                scroll.set(container);
                container.addView(column);
                host.setContentView(container);
                var first=new TextView(host);
                column.addView(first,200,100);
                column.observeBubble(first,top::countDown);
                column.addView(new TextView(host),200,5000);
                var last=new TextView(host);
                column.addView(last,200,100);
                column.observeBubble(last,()->{calls.incrementAndGet();ready.countDown();});
            });
            assertTrue(top.await(8,TimeUnit.SECONDS));
            scene.onActivity(host->{assertEquals(0,calls.get());scroll.get().scrollTo(0,5100);});
            assertTrue(ready.await(8,TimeUnit.SECONDS));
            scene.onActivity(host->assertEquals(1,calls.get()));
        }
    }
}
