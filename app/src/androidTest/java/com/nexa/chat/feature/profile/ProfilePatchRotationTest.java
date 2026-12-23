package com.nexa.chat.feature.profile;

import static org.junit.Assert.*;

import android.widget.EditText;
import android.widget.TextView;
import androidx.lifecycle.ViewModelStore;
import androidx.test.core.app.ActivityScenario;
import androidx.test.platform.app.InstrumentationRegistry;
import com.google.gson.JsonObject;
import com.nexa.chat.MainActivity;
import com.nexa.chat.R;
import com.nexa.chat.feature.auth.session.ForegroundAuthSession.SelfProfile;
import java.util.UUID;
import org.junit.Test;

public final class ProfilePatchRotationTest {
    @Test public void pendingPatchReattachesOnceAndConflictKeepsDraft() throws Exception {
        UUID user = UUID.randomUUID();
        var profile = SelfProfile.parse("{\"id\":\"" + user + "\",\"displayName\":\"An\","
                + "\"bio\":\"Bio\",\"avatarUrl\":null,\"profileComplete\":true,\"version\":7}", user);
        var store = new ViewModelStore();
        var pending = new ProfileMutation() {
            int count;
            Completion completion;
            public boolean current(UUID id) { return user.equals(id); }
            public Runnable submit(JsonObject edit, Completion done) {
                assertEquals(7, edit.get("expectedVersion").getAsLong());
                assertTrue(edit.get("bio").isJsonNull());
                completion = done;
                count++;
                return () -> {};
            }
        };
        try (var host = ActivityScenario.launch(MainActivity.class)) {
            host.onActivity(a -> {
                a.getSupportFragmentManager().beginTransaction().replace(R.id.main_content,
                        ProfileFragment.editable(profile, store, pending)).commitNow();
                a.findViewById(R.id.profile_edit).performClick();
                ((EditText) a.findViewById(R.id.profile_name)).setText("Draft");
                ((EditText) a.findViewById(R.id.profile_bio)).setText("");
                a.findViewById(R.id.profile_save).performClick();
                assertFalse(a.findViewById(R.id.profile_save).isEnabled());
            });
            host.recreate();
            host.onActivity(a -> {
                a.getSupportFragmentManager().beginTransaction().replace(R.id.main_content,
                        ProfileFragment.editable(profile, store, pending)).commitNow();
                assertFalse(a.findViewById(R.id.profile_save).isEnabled());
                assertEquals(1, pending.count);
                pending.completion.finish(ProfileMutation.Result.CONFLICT, null);
                assertEquals("Draft", ((EditText) a.findViewById(R.id.profile_name)).getText().toString());
                assertEquals(a.getString(R.string.profile_reload),
                        ((TextView) a.findViewById(R.id.profile_save)).getText().toString());
            });
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(store::clear);
        }
    }
}
