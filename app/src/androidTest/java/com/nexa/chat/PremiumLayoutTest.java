package com.nexa.chat;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.TextView;
import androidx.appcompat.view.ContextThemeWrapper;
import androidx.test.platform.app.InstrumentationRegistry;
import com.nexa.chat.ui.MessageColumn;
import java.io.FileOutputStream;
import java.time.Instant;
import java.util.Locale;
import org.junit.Test;
import static org.junit.Assert.*;

/** Test-only static layout checks. No account, activity, network or permission fixture. */
public class PremiumLayoutTest {
    @Test public void layoutsAtDifferentWidths() {
        var runner = InstrumentationRegistry.getInstrumentation();
        runner.runOnMainSync(() -> {
            Context app = runner.getTargetContext();
            for (int width : new int[]{320, 412, 600}) {
                for (boolean dark : new boolean[]{false, true}) {
                    Configuration config = new Configuration(app.getResources().getConfiguration());
                    config.uiMode = (config.uiMode & ~Configuration.UI_MODE_NIGHT_MASK)
                            | (dark ? Configuration.UI_MODE_NIGHT_YES : Configuration.UI_MODE_NIGHT_NO);
                    config.setLocale(Locale.forLanguageTag(dark ? "vi" : "en"));
                    config.fontScale = width == 320 ? 1.3f : 1f;
                    config.screenWidthDp = width;
                    var themed = new ContextThemeWrapper(app.createConfigurationContext(config), R.style.Theme_NEXAChat);
                    var inflater = LayoutInflater.from(themed);
                    for (int id : new int[]{R.layout.fragment_auth, R.layout.fragment_contacts,
                            R.layout.fragment_profile, R.layout.fragment_home, R.layout.groups_activity,
                            R.layout.groups_row}) {
                        View root = inflater.inflate(id, null, false);
                        if (id == R.layout.fragment_auth) {
                            ((TextView) root.findViewById(R.id.auth_title)).setText(R.string.auth_sign_in);
                            ((TextView) root.findViewById(R.id.auth_description)).setText(R.string.auth_phone_description);
                            ((TextView) root.findViewById(R.id.auth_submit)).setText(R.string.auth_sign_in);
                            ((TextView) root.findViewById(R.id.auth_switch)).setText(R.string.auth_register);
                        }
                        if (id == R.layout.fragment_profile) {
                            root.findViewById(R.id.profile_notice).setVisibility(View.GONE);
                            root.findViewById(R.id.profile_settings).setVisibility(View.VISIBLE);
                        }
                        draw(root, width, dark, app.getResources().getResourceEntryName(id));
                        if (id == R.layout.fragment_auth) {
                            View button = root.findViewById(R.id.auth_submit);
                            assertTrue(button.getHeight() >= 48 * config.densityDpi / 160);
                        }
                    }
                    MessageColumn column = new MessageColumn(themed);
                    column.message("NEXA Chat", false, Instant.EPOCH);
                    column.message(themed.getString(R.string.auth_phone_description), true, Instant.EPOCH);
                    assertEquals(5, column.getChildCount());
                    draw(column, width, dark, "bubble_sample");
                    column.reset();
                    assertEquals(0, column.getChildCount());
                }
            }
        });
    }

    private void draw(View root, int width, boolean dark, String name) {
        Context context = root.getContext();
        float density = context.getResources().getDisplayMetrics().density;
        int w = Math.round(width * density), h = Math.round(820 * density);
        root.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
        root.layout(0, 0, w, h);
        assertEquals(w, root.getWidth());
        if (!"yes".equals(InstrumentationRegistry.getArguments().getString("exportLayouts"))) return;
        Bitmap image = Bitmap.createBitmap(width, 820, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(image);
        canvas.drawColor(context.getColor(R.color.home_background));
        canvas.scale(width / (float) w, 820f / h);
        root.draw(canvas);
        String file = "preview_" + width + (dark ? "_vi_" : "_en_") + name + ".png";
        try (FileOutputStream stream = context.openFileOutput(file, Context.MODE_PRIVATE)) {
            image.compress(Bitmap.CompressFormat.PNG, 100, stream);
        } catch (java.io.IOException e) { throw new AssertionError(e); }
        finally { image.recycle(); }
    }
}
