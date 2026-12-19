package com.nexa.chat.feature.messaging.realtime;

import android.content.Intent;
import android.widget.*;
import androidx.test.core.app.ActivityScenario;
import com.nexa.chat.MainActivity;
import com.nexa.chat.ui.ConversationScreen;
import com.nexa.chat.ui.MessageColumn;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.junit.Test;
import static org.junit.Assert.*;

public class ScopedMediaDeviceTest {
    private static ConversationScreen show(MainActivity activity) {
        var scroll = new ScrollView(activity);
        scroll.addView(new MessageColumn(activity));
        var body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        body.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        var screen = new ConversationScreen(activity, false, "Fixture", scroll, body, null);
        screen.bind(() -> true, list -> {});
        screen.show();
        return screen;
    }

    @Test public void lateVideoAfterPopIsErasedWithoutReopeningPage() {
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(activity -> {
                var screen = show(activity);
                var callback = new AtomicReference<Consumer<byte[]>>();
                var file = new ConversationImages.Entry(UUID.randomUUID(), "video/mp4", "clip.mp4",
                        callback::set, () -> {});
                new ScopedVideo(activity, screen, () -> true).open(file);
                screen.pop();
                byte[] data = {0, 0, 0, 8, 'f', 't', 'y', 'p'};
                callback.get().accept(data);
                assertArrayEquals(new byte[data.length], data);
                assertTrue(screen.isShowing());
                screen.dismiss();
            });
        }
    }

    @Test public void explicitReadOnlyGrantsAreReplacedAndRetiredWithConversation() {
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(activity -> {
                var screen = show(activity);
                var scope = new ConversationImages(activity, screen, () -> true);
                var resolver = activity.getContentResolver();
                var data = "%PDF-1.7".getBytes(StandardCharsets.US_ASCII);
                var view = SharedPhoto.issue(activity, scope, "application/pdf", data, true);
                assertNotNull(view);
                assertEquals(Intent.ACTION_VIEW, view.getAction());
                assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, view.getFlags());
                assertEquals("content", view.getData().getScheme());
                assertEquals(activity.getPackageName() + ".sharedphoto", view.getData().getAuthority());
                assertEquals("application/pdf", resolver.getType(view.getData()));
                assertEquals(view.getData(), view.getClipData().getItemAt(0).getUri());
                try (var fd = resolver.openFileDescriptor(view.getData(), "r")) {
                    assertNotNull(fd);
                    byte[] tail = new byte[3];
                    assertEquals(3, android.system.Os.pread(fd.getFileDescriptor(), tail, 0, 3, 5));
                    assertArrayEquals(new byte[]{'1', '.', '7'}, tail);
                } catch (java.io.IOException | android.system.ErrnoException failure) {
                    throw new AssertionError(failure);
                }
                try (var ignored = resolver.openFileDescriptor(view.getData(), "rw")) {
                    fail("Write access must be refused");
                } catch (java.io.FileNotFoundException | SecurityException denied) {
                    // Expected even for the provider's own UID.
                } catch (java.io.IOException failure) { throw new AssertionError(failure); }
                byte[] clip = {0, 0, 0, 8, 'f', 't', 'y', 'p'};
                assertNull(SharedPhoto.issue(activity, scope, "video/mp4", clip.clone(), true));
                var send = SharedPhoto.issue(activity, scope, "video/mp4", clip, false);
                assertNotNull(send);
                assertEquals(Intent.ACTION_SEND, send.getAction());
                assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, send.getFlags());
                var uri = send.getClipData().getItemAt(0).getUri();
                assertEquals(uri, send.getParcelableExtra(Intent.EXTRA_STREAM));
                assertEquals("video/mp4", resolver.getType(uri));
                assertNull(resolver.getType(view.getData()));
                assertArrayEquals(new byte[data.length], data);
                scope.close();
                assertNull(resolver.getType(uri));
                assertArrayEquals(new byte[clip.length], clip);
                screen.dismiss();
            });
        }
    }
}
