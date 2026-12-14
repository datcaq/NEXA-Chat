package com.nexa.chat.feature.profile;

import android.graphics.Bitmap;
import android.graphics.Color;
import android.provider.MediaStore;
import android.widget.ImageView;
import androidx.lifecycle.ViewModelProvider;
import androidx.test.core.app.ActivityScenario;
import androidx.test.platform.app.InstrumentationRegistry;
import com.nexa.chat.MainActivity;
import com.nexa.chat.R;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.Test;
import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

/** Opt-in interactive smoke. Select only the generated blue NEXA image in the OS picker. */
public class RealAvatarPickerTest {
    @Test public void selectThroughSystemPicker() throws Exception {
        assumeTrue("true".equals(InstrumentationRegistry.getArguments().getString("realPicker")));
        var resolver = InstrumentationRegistry.getInstrumentation().getTargetContext().getContentResolver();
        var values = new android.content.ContentValues();
        String name = "NEXA-TV1-" + System.currentTimeMillis() + ".png";
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        values.put(MediaStore.MediaColumns.MIME_TYPE, "image/png");
        values.put(MediaStore.MediaColumns.IS_PENDING, 1);
        var uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
        assertNotNull(uri);
        int blue = Color.rgb(21, 103, 209);
        try {
            try (var stream = resolver.openOutputStream(uri)) {
                assertNotNull(stream);
                var image = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888);
                image.eraseColor(blue);
                assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, stream));
            }
            values.clear();
            values.put(MediaStore.MediaColumns.IS_PENDING, 0);
            assertEquals(1, resolver.update(uri, values, null, null));
            android.util.Log.i("NexaPicker", "Select " + name);
            var ready = new CountDownLatch(1);
            try (var host = ActivityScenario.launch(MainActivity.class)) {
                host.onActivity(activity -> {
                    var fragment = new ProfileFragment(null, "Local preview", "");
                    activity.getSupportFragmentManager().beginTransaction()
                            .replace(R.id.main_content, fragment).commitNow();
                    var model = new ViewModelProvider(fragment).get(ProfileViewModel.class);
                    model.avatarState().observe(fragment.getViewLifecycleOwner(), state -> {
                        if (state == ProfileViewModel.AvatarState.PREVIEW) ready.countDown();
                    });
                    assertTrue(activity.findViewById(R.id.profile_edit).performClick());
                    assertTrue(activity.findViewById(R.id.profile_choose_avatar).performClick());
                });
                assertTrue("Choose the generated blue PNG", ready.await(240, TimeUnit.SECONDS));
                host.onActivity(activity -> {
                    ImageView view = activity.findViewById(R.id.profile_avatar);
                    var decoded = ((android.graphics.drawable.BitmapDrawable) view.getDrawable()).getBitmap();
                    assertEquals(blue, decoded.getPixel(0, 0));
                    assertEquals(activity.getString(R.string.profile_local_avatar), view.getContentDescription());
                    assertTrue(activity.findViewById(R.id.profile_cancel).performClick());
                    assertEquals(activity.getString(R.string.profile_avatar_preview), view.getContentDescription());
                });
            }
        } finally {
            assertEquals(1, resolver.delete(uri, null, null));
        }
    }
}
