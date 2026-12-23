package com.nexa.chat;

import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.platform.app.InstrumentationRegistry;
import com.nexa.chat.ui.MessageColumn;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Test;
import static org.junit.Assert.*;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;

public class PremiumInteractionTest {
    @Test public void copyMenuRequiresCurrentVisibleProjectionAndResets() {
        var owner = new AtomicBoolean(false);
        var ref = new AtomicReference<MessageColumn>();
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(host -> {
                var column = new MessageColumn(host);
                ref.set(column);
                host.addContentView(column, new ViewGroup.LayoutParams(-1, -1));
                column.message("Example", false, null, "Example", owner::get);
            });
            onView(withText("Example")).check(matches(isDisplayed()));
            scenario.onActivity(host -> {
                var bubble = (TextView) ref.get().getChildAt(0);
                assertFalse(bubble.performLongClick());
                owner.set(true);
                assertTrue(bubble.performLongClick());
            });
            onView(withText(android.R.string.copy)).inRoot(
                    androidx.test.espresso.matcher.RootMatchers.isPlatformPopup())
                    .perform(new androidx.test.espresso.ViewAction() {
                        public org.hamcrest.Matcher<View> getConstraints() {
                            return androidx.test.espresso.matcher.ViewMatchers.isAssignableFrom(TextView.class);
                        }
                        public String getDescription() { return "Await popup visible bounds"; }
                        public void perform(androidx.test.espresso.UiController ui, View label) {
                            long end = android.os.SystemClock.uptimeMillis() + 2000;
                            while (!isDisplayed().matches(label) && android.os.SystemClock.uptimeMillis() < end) {
                                ui.loopMainThreadForAtLeast(16);
                            }
                            if ("yes".equals(InstrumentationRegistry.getArguments().getString("exportLayouts"))
                                    && isDisplayed().matches(label)) {
                                // Export only this synthetic test menu, never the Activity or device screen.
                                View popup = label.getRootView();
                                var bitmap = android.graphics.Bitmap.createBitmap(popup.getWidth(), popup.getHeight(),
                                        android.graphics.Bitmap.Config.ARGB_8888);
                                try (var out = label.getContext().openFileOutput("v3-copy.png", 0)) {
                                    popup.draw(new android.graphics.Canvas(bitmap));
                                    bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out);
                                } catch (java.io.IOException ex) { throw new AssertionError(ex); }
                                finally { bitmap.recycle(); }
                            }
                        }
                    }).check(matches(isDisplayed()));
            scenario.onActivity(host -> {
                owner.set(false);
                View stale = ref.get().getChildAt(0);
                // Android routes an unhandled long press to its parent. Probe while attached.
                assertFalse(stale.performLongClick());
                ref.get().reset();
                assertNull(stale.getParent());
                assertFalse(stale.isAttachedToWindow());
                assertEquals(0, ref.get().getChildCount());
            });
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            onView(withText(android.R.string.copy)).check(
                    androidx.test.espresso.assertion.ViewAssertions.doesNotExist());
        }
    }
}
