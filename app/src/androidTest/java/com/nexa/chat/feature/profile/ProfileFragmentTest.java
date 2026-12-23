package com.nexa.chat.feature.profile;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.res.Configuration;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.lifecycle.ViewModel;
import androidx.lifecycle.ViewModelProvider;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import com.google.android.material.textfield.TextInputLayout;
import com.nexa.chat.MainActivity;
import com.nexa.chat.R;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.ArrayDeque;
import java.util.Locale;
import java.util.Queue;
import java.util.concurrent.atomic.AtomicBoolean;

@RunWith(AndroidJUnit4.class)
public final class ProfileFragmentTest {
    @Test
    public void validatesNameAndRetainsDraftAcrossRecreationUntilCancel() {
        try (ActivityScenario<MainActivity> host = launchProfile(new ProfileFragment())) {
            host.onActivity(activity -> {
                assertFalse(name(activity).isEnabled());
                click(activity, R.id.profile_edit);
                name(activity).setText(" ");
                click(activity, R.id.profile_save);
                TextInputLayout nameField = activity.findViewById(R.id.profile_name_field);
                assertEquals(activity.getString(R.string.profile_name_required),
                        nameField.getError().toString());
                name(activity).setText("An Nguyễn");
                bio(activity).setText("Xin chào");
            });
            host.recreate();
            host.onActivity(activity -> {
                assertTrue(name(activity).isEnabled());
                assertEquals("An Nguyễn", name(activity).getText().toString());
                assertEquals("Xin chào", bio(activity).getText().toString());
                click(activity, R.id.profile_cancel);
                assertEquals(activity.getString(R.string.profile_mock_name),
                        name(activity).getText().toString());
                assertEquals("", bio(activity).getText().toString());
                assertFalse(name(activity).isEnabled());
            });
        }
    }

    @Test
    public void mockSaveShowsLoadingSurvivesRecreationAndCanRetryAfterError() {
        Queue<Runnable> pending = new ArrayDeque<>();
        AtomicBoolean success = new AtomicBoolean();
        ViewModelProvider.Factory factory = new ViewModelProvider.Factory() {
            @NonNull
            @Override
            public <T extends ViewModel> T create(@NonNull Class<T> type) {
                return type.cast(new ProfileViewModel(pending::add, success::get));
            }
        };
        try (ActivityScenario<MainActivity> host = launchProfile(new ProfileFragment(factory))) {
            host.onActivity(activity -> {
                click(activity, R.id.profile_edit);
                name(activity).setText("An");
                bio(activity).setText("Mock bio");
                click(activity, R.id.profile_save);
                assertSaving(activity);
            });
            host.recreate();
            host.onActivity(activity -> {
                assertSaving(activity);
                assertEquals(1, pending.size());
                pending.remove().run();
                assertFalse(activity.findViewById(R.id.profile_progress).isShown());
                assertTrue(name(activity).isEnabled());
                assertEquals("An", name(activity).getText().toString());
                assertEquals("Mock bio", bio(activity).getText().toString());
                assertFeedback(activity, R.string.profile_save_error);

                success.set(true);
                click(activity, R.id.profile_save);
                assertSaving(activity);
                pending.remove().run();
                assertFeedback(activity, R.string.profile_saved_mock);
                assertFalse(name(activity).isEnabled());
                assertEquals("An", name(activity).getText().toString());
                assertEquals("Mock bio", bio(activity).getText().toString());
            });
        }
    }

    @Test
    public void profileResourcesSupportVietnameseAndEnglishWhileLauncherStaysOnAuth() {
        try (ActivityScenario<MainActivity> host = ActivityScenario.launch(MainActivity.class)) {
            host.onActivity(activity -> {
                assertNotNull(activity.findViewById(R.id.auth_title));
                assertNull(activity.findViewById(R.id.profile_screen));
                Configuration config = new Configuration(activity.getResources().getConfiguration());
                config.setLocale(Locale.ENGLISH);
                assertEquals("Profile", activity.createConfigurationContext(config)
                        .getString(R.string.profile_title));
                config.setLocale(Locale.forLanguageTag("vi"));
                assertEquals("Hồ sơ", activity.createConfigurationContext(config)
                        .getString(R.string.profile_title));
                assertEquals("Vui lòng nhập tên hiển thị.", activity.createConfigurationContext(config)
                        .getString(R.string.profile_name_required));
            });
        }
    }

    @Test
    public void verifiedProfileKeepsServerValuesWhenLocalDraftIsCheckedAndCancelled() {
        try (ActivityScenario<MainActivity> host = launchProfile(new ProfileFragment(null, "Account A", "Server bio"))) {
            host.onActivity(activity -> {
                assertEquals("Account A", name(activity).getText().toString());
                assertEquals("Server bio", bio(activity).getText().toString());
                click(activity, R.id.profile_edit);
                name(activity).setText(" ");
                click(activity, R.id.profile_save);
                var field = (TextInputLayout) activity.findViewById(R.id.profile_name_field);
                assertNotNull(field.getError());
                name(activity).setText("Unsaved name");
                click(activity, R.id.profile_save);
                assertFeedback(activity, R.string.profile_update_unavailable);
                assertEquals("Unsaved name", name(activity).getText().toString());
                click(activity, R.id.profile_cancel);
                assertEquals("Account A", name(activity).getText().toString());
            });
        }
    }

    @Test
    public void languageSettingChangesAndRetainsVietnameseAcrossActivityRecreation() {
        var instrumentation = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation();
        var previous = androidx.appcompat.app.AppCompatDelegate.getApplicationLocales();
        var profile = new ProfileFragment(null, "Account", "");
        try (ActivityScenario<MainActivity> host = launchProfile(profile)) {
            host.onActivity(activity -> {
                var dialog = profile.showLanguageSettings();
                var choices = dialog.getListView();
                assertEquals(activity.getString(R.string.profile_language_system),
                        choices.getAdapter().getItem(2).toString());
                assertEquals("Tiếng Việt", choices.getAdapter().getItem(1).toString());
                assertTrue(choices.performItemClick(null, 1, choices.getAdapter().getItemId(1)));
            });
            host.recreate();
            host.onActivity(activity -> {
                assertEquals("vi", activity.getResources().getConfiguration().getLocales().get(0).getLanguage());
                assertEquals("Hồ sơ", activity.getString(R.string.profile_title));
            });
        } finally {
            instrumentation.runOnMainSync(() -> androidx.appcompat.app.AppCompatDelegate.setApplicationLocales(previous));
            instrumentation.waitForIdleSync();
        }
    }

    @Test
    public void verifiedDraftSurvivesRemountButNotScopeRetirement() {
        var store = new androidx.lifecycle.ViewModelStore();
        try (var host = launchProfile(new ProfileFragment(null, "A", "Original").useSessionStore(store))) {
            host.onActivity(activity -> {
                click(activity, R.id.profile_edit);
                name(activity).setText("Draft A");
                bio(activity).setText("Private");
                click(activity, R.id.profile_save);
            });
            host.recreate();
            host.onActivity(activity -> {
                activity.getSupportFragmentManager().beginTransaction().replace(R.id.main_content,
                        new ProfileFragment(null, "A", "Original").useSessionStore(store)).commitNow();
                assertEquals("Draft A", name(activity).getText().toString());
                assertEquals("Private", bio(activity).getText().toString());
                assertFeedback(activity, R.string.profile_update_unavailable);
                store.clear();
                activity.getSupportFragmentManager().beginTransaction().replace(R.id.main_content,
                        new ProfileFragment(null, "B", "Other").useSessionStore(store)).commitNow();
                assertEquals("B", name(activity).getText().toString());
                assertEquals("Other", bio(activity).getText().toString());
                assertFalse(name(activity).isEnabled());
                store.clear();
            });
        }
    }

    @Test
    public void avatarIsLocalOnlyAndClearedOnCancelAndScopeRetirement() throws Exception {
        var bytes = new java.io.ByteArrayOutputStream();
        var source = android.graphics.Bitmap.createBitmap(1200, 600, android.graphics.Bitmap.Config.ARGB_8888);
        assertTrue(source.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, bytes));
        var preview = AvatarPreview.decode(new java.io.ByteArrayInputStream(bytes.toByteArray()));
        assertTrue(preview.getWidth() <= 512);
        assertEquals(preview.getWidth(), 2 * preview.getHeight());
        var store = new androidx.lifecycle.ViewModelStore();
        var profile = new ProfileFragment(null, "A", "").useSessionStore(store);
        try (var host = launchProfile(profile)) {
            host.onActivity(activity -> {
                var model = new ViewModelProvider(() -> store).get(ProfileViewModel.class);
                click(activity, R.id.profile_edit);
                assertEquals(View.VISIBLE, activity.findViewById(R.id.profile_choose_avatar).getVisibility());
                model.selectAvatar(activity.getContentResolver(), android.net.Uri.parse("file:///invalid"));
                assertEquals(ProfileViewModel.AvatarState.ERROR, model.avatarState().getValue());
                model.finishPreview(model.beginPreview(), preview);
                assertEquals(ProfileViewModel.AvatarState.PREVIEW, model.avatarState().getValue());
            });
            host.recreate();
            host.onActivity(activity -> {
                activity.getSupportFragmentManager().beginTransaction().replace(R.id.main_content,
                        new ProfileFragment(null, "A", "").useSessionStore(store)).commitNow();
                var model = new ViewModelProvider(() -> store).get(ProfileViewModel.class);
                var image = (android.widget.ImageView) activity.findViewById(R.id.profile_avatar);
                assertEquals(preview, ((android.graphics.drawable.BitmapDrawable) image.getDrawable()).getBitmap());
                model.selectAvatar(activity.getContentResolver(), null);
                assertEquals(ProfileViewModel.AvatarState.PREVIEW, model.avatarState().getValue());
                model.selectAvatar(activity.getContentResolver(), android.net.Uri.parse("file:///invalid"));
                assertEquals(ProfileViewModel.AvatarState.ERROR, model.avatarState().getValue());
                assertEquals(preview, model.preview());
                TextView status = activity.findViewById(R.id.profile_avatar_status);
                assertEquals(activity.getString(R.string.profile_image_replacement_error), status.getText());
                assertEquals(activity.getString(R.string.profile_local_avatar), image.getContentDescription());
                click(activity, R.id.profile_cancel);
                assertNull(model.preview());
                click(activity, R.id.profile_edit);
                model.finishPreview(model.beginPreview(), preview);
                int pending = model.beginPreview();
                store.clear();
                model.finishPreview(pending, preview);
                assertNull(model.preview());
                assertEquals(ProfileViewModel.AvatarState.EMPTY, model.avatarState().getValue());
            });
        }
    }

    // Substitute only the external picker result. Read a real, unpublished MediaStore row.
    @androidx.test.filters.SdkSuppress(minSdkVersion = 29)
    @Test
    public void systemPickerResultLoadsContentUriIntoVerifiedDraft() throws Exception {
        var instrumentation = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation();
        var resolver = instrumentation.getTargetContext().getContentResolver();
        var values = new android.content.ContentValues();
        values.put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME,
                "nexa-preview-" + java.util.UUID.randomUUID() + ".png");
        values.put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "image/png");
        values.put(android.provider.MediaStore.MediaColumns.IS_PENDING, 1);
        var uri = resolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
        assertNotNull(uri);
        try {
            try (var stream = resolver.openOutputStream(uri)) {
                assertNotNull(stream);
                var source = android.graphics.Bitmap.createBitmap(64, 64, android.graphics.Bitmap.Config.ARGB_8888);
                source.eraseColor(android.graphics.Color.BLUE);
                assertTrue(source.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, stream));
            }
            var filter = new android.content.IntentFilter(android.content.Intent.ACTION_GET_CONTENT);
            filter.addCategory(android.content.Intent.CATEGORY_OPENABLE);
            filter.addDataType("image/*");
            var result = new android.app.Instrumentation.ActivityResult(android.app.Activity.RESULT_OK,
                    new android.content.Intent().setData(uri));
            var monitor = instrumentation.addMonitor(filter, result, true);
            try (var host = launchProfile(new ProfileFragment(null, "A", ""))) {
                var ready = new java.util.concurrent.CountDownLatch(1);
                host.onActivity(activity -> {
                    var fragment = activity.getSupportFragmentManager().findFragmentById(R.id.main_content);
                    var model = new ViewModelProvider(fragment).get(ProfileViewModel.class);
                    model.avatarState().observe(fragment.getViewLifecycleOwner(), state -> {
                        if (state == ProfileViewModel.AvatarState.PREVIEW) ready.countDown();
                    });
                    click(activity, R.id.profile_edit);
                    click(activity, R.id.profile_choose_avatar);
                });
                assertEquals(1, monitor.getHits());
                assertTrue(ready.await(15, java.util.concurrent.TimeUnit.SECONDS));
                host.onActivity(activity -> {
                    var image = (android.widget.ImageView) activity.findViewById(R.id.profile_avatar);
                    var bitmap = ((android.graphics.drawable.BitmapDrawable) image.getDrawable()).getBitmap();
                    assertEquals(android.graphics.Color.BLUE, bitmap.getPixel(0, 0));
                    assertEquals(activity.getString(R.string.profile_local_avatar), image.getContentDescription());
                });
            } finally {
                instrumentation.removeMonitor(monitor);
            }
        } finally {
            resolver.delete(uri, null, null);
        }
    }

    @Test(expected = java.io.IOException.class)
    public void corruptImageRejected() throws Exception {
        AvatarPreview.decode(new java.io.ByteArrayInputStream(new byte[] {1, 2, 3}));
    }

    @Test
    public void languageChoiceReturnsFromEnglishToSystem() {
        var instrumentation = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation();
        var previous = androidx.appcompat.app.AppCompatDelegate.getApplicationLocales();
        try {
            for (int choice : new int[] {0, 2}) {
                var profile = new ProfileFragment(null, "Local", "");
                try (var host = launchProfile(profile)) {
                    host.onActivity(activity -> {
                        var list = profile.showLanguageSettings().getListView();
                        assertTrue(list.performItemClick(null, choice, list.getAdapter().getItemId(choice)));
                    });
                    host.recreate();
                    host.onActivity(activity -> {
                        var locales = androidx.appcompat.app.AppCompatDelegate.getApplicationLocales();
                        if (choice == 0) {
                            assertEquals("en", locales.get(0).getLanguage());
                            assertEquals("Choose photo", activity.getString(R.string.profile_choose_avatar));
                        } else {
                            assertTrue(locales.isEmpty());
                            assertEquals(android.content.res.Resources.getSystem().getConfiguration()
                                            .getLocales().get(0).getLanguage(),
                                    activity.getResources().getConfiguration().getLocales().get(0).getLanguage());
                        }
                    });
                }
            }
        } finally {
            instrumentation.runOnMainSync(() -> androidx.appcompat.app.AppCompatDelegate.setApplicationLocales(previous));
            instrumentation.waitForIdleSync();
        }
    }

    private static ActivityScenario<MainActivity> launchProfile(ProfileFragment fragment) {
        ActivityScenario<MainActivity> host = ActivityScenario.launch(MainActivity.class);
        try {
            host.onActivity(activity -> activity.getSupportFragmentManager().beginTransaction()
                    .replace(R.id.main_content, fragment).commitNow());
            return host;
        } catch (RuntimeException | Error failure) {
            host.close();
            throw failure;
        }
    }

    private static void assertSaving(MainActivity activity) {
        assertEquals(View.VISIBLE, activity.findViewById(R.id.profile_progress).getVisibility());
        assertFalse(activity.findViewById(R.id.profile_save).isEnabled());
        assertFalse(activity.findViewById(R.id.profile_cancel).isEnabled());
        assertFalse(name(activity).isEnabled());
        assertFeedback(activity, R.string.profile_saving);
    }

    private static void assertFeedback(MainActivity activity, int message) {
        TextView feedback = activity.findViewById(R.id.profile_feedback);
        assertEquals(View.VISIBLE, feedback.getVisibility());
        assertEquals(activity.getString(message), feedback.getText().toString());
    }

    private static void click(MainActivity activity, int id) {
        activity.findViewById(id).performClick();
    }

    private static EditText name(MainActivity activity) {
        return activity.findViewById(R.id.profile_name);
    }

    private static EditText bio(MainActivity activity) {
        return activity.findViewById(R.id.profile_bio);
    }
}
