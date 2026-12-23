package com.nexa.chat.ui;

import android.view.View;
import android.widget.LinearLayout;
import androidx.test.core.app.ActivityScenario;
import com.nexa.chat.MainActivity;
import com.nexa.chat.ui.CallPanel.Action;
import com.nexa.chat.ui.CallPanel.State;
import org.junit.Test;
import static org.junit.Assert.*;

public class CallPanelTest {
    @Test public void controllerWithoutSignalingOffersOnlyUnavailableActions() {
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(host -> {
                var controller = new com.nexa.chat.feature.calling.CallController(
                        () -> true, a -> false, null, null);
                var port = controller.bind(host,"fixture");
                var row = new LinearLayout(host);
                var panel = new CallPanel(host,row,port);
                var slot = (LinearLayout)row.getChildAt(0);
                assertEquals(2,slot.getChildCount());
                assertFalse(slot.getChildAt(0).isEnabled());
                assertFalse(slot.getChildAt(1).isEnabled());
                assertEquals(host.getString(com.nexa.chat.R.string.v4_voice_off),
                        slot.getChildAt(0).getContentDescription());
                assertEquals(host.getString(com.nexa.chat.R.string.v4_video_off),
                        slot.getChildAt(1).getContentDescription());
                assertFalse(port.available(Action.VOICE));
                assertFalse(port.available(Action.VIDEO));
                assertTrue(slot.getChildAt(0).performClick());
                assertTrue(slot.getChildAt(1).performClick());
                assertNull(port.state());
                assertFalse(port.cameraOn());
                assertTrue(port.muted());
                controller.close();
                assertFalse(port.current());
                assertEquals(0,row.getChildCount());
                panel.close();
            });
        }
    }

    @Test public void staleControlsAreRetiredOnRefreshEvenWithinTheSameAccount() {
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(host -> {
                var scope = new Scope();
                scope.capability = true;
                var row = new LinearLayout(host);
                var panel = new CallPanel(host, row, scope);
                var slot = (LinearLayout) row.getChildAt(0);
                View stale = slot.getChildAt(0);
                scope.update.run();
                assertNotSame(stale, slot.getChildAt(0));
                stale.performClick();
                assertEquals(0, scope.dispatched);
                panel.close();
                assertEquals(1, scope.disposed);
                assertEquals(0, row.getChildCount());
            });
        }
    }

    @Test public void groupInvitationWithBlankTitleRetiresOnScopeLoss() {
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            var scope = new Scope();
            scope.displayed = State.INCOMING;
            scenario.onActivity(host -> new CallPanel(host, new LinearLayout(host), scope, true));
            androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withText(
                    org.hamcrest.Matchers.startsWith(androidx.test.platform.app.InstrumentationRegistry
                            .getInstrumentation().getTargetContext().getString(com.nexa.chat.R.string.projection_group))))
                    .inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog())
                    .check(androidx.test.espresso.assertion.ViewAssertions.matches(
                            androidx.test.espresso.matcher.ViewMatchers.isDisplayed()));
            scenario.onActivity(host -> {
                scope.current = false;
                scope.update.run();
                assertEquals(1, scope.disposed);
                assertEquals(0, scope.dispatched);
            });
        }
    }

    static final class Scope implements CallPanel.Port {
        boolean current = true, capability;
        int dispatched, disposed;
        Runnable update;
        public boolean current() { return current; }
        public boolean allowed(Action a) { return capability && (a == Action.VOICE || a == Action.VIDEO); }
        public boolean video() { return false; }
        public boolean muted() { return false; }
        public boolean speaker() { return false; }
        public boolean cameraOn() { return false; }
        State displayed;
        public State state() { return displayed; }
        public String identity() { return ""; }
        public long connectedElapsedRealtime() { return 0; }
        public java.util.List<View> tiles() { return java.util.Collections.emptyList(); }
        public void dispatch(Action a) { dispatched++; }
        public void observe(Runnable r) { update = r; }
        public void detach() { disposed++; }
    }

    @Test public void noCapabilityNoButtonsAndRetiredClickCannotPromptOrDispatch() {
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(host -> {
                var row = new LinearLayout(host);
                var scope = new Scope();
                var panel = new CallPanel(host,row,scope);
                var slot = (LinearLayout)row.getChildAt(0);
                assertEquals(0,slot.getChildCount());
                scope.capability = true;
                scope.update.run();
                assertEquals(2,slot.getChildCount());
                View stale = slot.getChildAt(1);
                assertTrue(stale.getLayoutParams().width >= Math.round(48*host.getResources().getDisplayMetrics().density));
                scope.current = false;
                scope.update.run();
                stale.performClick();
                scope.update.run();
                panel.close();
                assertEquals(0,row.getChildCount());
                assertEquals(0,scope.dispatched);
                assertEquals(1,scope.disposed);
            });
        }
    }
}
