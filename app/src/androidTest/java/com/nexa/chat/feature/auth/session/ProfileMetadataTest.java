package com.nexa.chat.feature.auth.session;

import static org.junit.Assert.*;

import android.widget.EditText;
import android.widget.TextView;
import androidx.lifecycle.ViewModelStore;
import androidx.test.core.app.ActivityScenario;
import com.nexa.chat.MainActivity;
import com.nexa.chat.R;
import com.nexa.chat.feature.profile.ProfileFragment;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.SocketTimeoutException;
import java.util.UUID;
import org.junit.Test;

public class ProfileMetadataTest {
    @Test public void nullableNameDoesNotEnterPreviewOrFetchAvatarAcrossRecreation() throws Exception {
        UUID user = UUID.randomUUID();
        var store = new ViewModelStore();
        try (var endpoint = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
             var host = ActivityScenario.launch(MainActivity.class)) {
            var profile = ForegroundAuthSession.SelfProfile.parse("{\"id\":\"" + user
                    + "\",\"displayName\":null,\"bio\":null,\"profileComplete\":false,"
                    + "\"version\":9223372036854775807,\"avatarUrl\":\"http://127.0.0.1:"
                    + endpoint.getLocalPort() + "/must-not-fetch\"}", user);
            host.onActivity(activity -> {
                mount(activity, profile, store);
                assertEquals(activity.getString(R.string.profile_incomplete_unavailable),
                        ((TextView) activity.findViewById(R.id.profile_notice)).getText().toString());
                var name = (EditText) activity.findViewById(R.id.profile_name);
                assertEquals("", name.getText().toString());
                assertTrue(activity.findViewById(R.id.profile_edit).performClick());
                name.setText("Local draft");
                assertTrue(activity.findViewById(R.id.profile_save).performClick());
                assertEquals(activity.getString(R.string.profile_update_unavailable),
                        ((TextView) activity.findViewById(R.id.profile_feedback)).getText().toString());
            });
            host.recreate();
            host.onActivity(activity -> {
                mount(activity, profile, store);
                assertEquals("Local draft", ((EditText) activity.findViewById(R.id.profile_name))
                        .getText().toString());
                assertTrue(activity.findViewById(R.id.profile_cancel).performClick());
                assertEquals("", ((EditText) activity.findViewById(R.id.profile_name)).getText().toString());
            });
            endpoint.setSoTimeout(500);
            try (var unexpected = endpoint.accept()) {
                fail("Avatar metadata triggered a network connection");
            } catch (SocketTimeoutException expected) {
                // No connection was queued during mount, edit or rotation.
            }
        } finally {
            androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().runOnMainSync(store::clear);
        }
    }

    private static void mount(MainActivity host, ForegroundAuthSession.SelfProfile profile,
                              ViewModelStore store) {
        host.getSupportFragmentManager().beginTransaction()
                .replace(R.id.main_content, ProfileFragment.forVerified(profile, store)).commitNow();
    }
}
