package com.nexa.chat.feature.messaging.inbox;

import androidx.test.core.app.ActivityScenario;
import androidx.test.platform.app.InstrumentationRegistry;
import com.nexa.chat.MainActivity;
import org.junit.Test;
import static org.junit.Assume.assumeTrue;


public class MapLaunchDeviceTest {
    @Test public void publicLandmarkOpensMaps() throws Exception {
        assumeTrue("true".equals(InstrumentationRegistry.getArguments().getString("nexaMapLaunch")));
        var device = InstrumentationRegistry.getInstrumentation().getUiAutomation();
        try (var activity = ActivityScenario.launch(MainActivity.class)) {
            activity.onActivity(host -> MapLauncher.open(host, new MapTarget(21.0285, 105.8522)));
            for (int i = 0; i < 60; i++) {
                var root = device.getRootInActiveWindow();
                if (root != null && "com.google.android.apps.maps".contentEquals(
                        String.valueOf(root.getPackageName()))) return;
                Thread.sleep(250);
            }
            org.junit.Assert.fail("Google Maps did not become foreground");
        }
    }
}
