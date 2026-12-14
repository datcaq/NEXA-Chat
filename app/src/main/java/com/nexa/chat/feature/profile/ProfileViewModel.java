package com.nexa.chat.feature.profile;

import android.content.ContentResolver;
import com.nexa.chat.feature.auth.session.ForegroundAuthSession.SelfProfile;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;

import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;

public final class ProfileViewModel extends ViewModel {
    enum Phase { VIEWING, EDITING, INVALID_NAME, UNSAVED, SAVING, SAVE_ERROR, SAVED }

    private final MutableLiveData<Phase> phase = new MutableLiveData<>(Phase.VIEWING);
    private final Executor mockScheduler;
    private final BooleanSupplier mockSaveSucceeds;
    private String name;
    private String bio;
    private String draftName;
    private String draftBio;
    private boolean cleared;
    enum AvatarState { EMPTY, LOADING, PREVIEW, ERROR }
    private final MutableLiveData<AvatarState> avatarState = new MutableLiveData<>(AvatarState.EMPTY);
    private final java.util.concurrent.ExecutorService decoder =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    private java.util.concurrent.Future<?> work;
    final String pickerKey = "avatar-" + java.util.UUID.randomUUID();
    private int generation;
    private Bitmap preview;

    LiveData<AvatarState> avatarState() { return avatarState; }
    Bitmap preview() { return preview; }

    void selectAvatar(ContentResolver resolver, Uri uri) {
        if (!hasDraft() || cleared || uri == null) return;
        int ticket = beginPreview();
        if (!ContentResolver.SCHEME_CONTENT.equals(uri.getScheme())) {
            finishPreview(ticket, null);
            return;
        }
        Handler main = new Handler(Looper.getMainLooper());
        work = decoder.submit(() -> {
            Bitmap bitmap;
            try (var input = resolver.openInputStream(uri)) {
                bitmap = AvatarPreview.decode(input);
            } catch (java.io.IOException | RuntimeException invalidImage) {
                main.post(() -> finishPreview(ticket, null));
                return;
            }
            main.post(() -> finishPreview(ticket, bitmap));
        });
    }

    int beginPreview() {
        if (work != null) work.cancel(true);
        avatarState.setValue(AvatarState.LOADING);
        return ++generation;
    }

    void finishPreview(int ticket, Bitmap bitmap) {
        if (cleared || ticket != generation || !hasDraft()) return;
        work = null;
        // A failed replacement must not discard an already selected draft.
        if (bitmap != null) preview = bitmap;
        avatarState.setValue(bitmap == null ? AvatarState.ERROR : AvatarState.PREVIEW);
    }

    private void discardPreview() {
        generation++;
        if (work != null) work.cancel(true);
        work = null;
        preview = null;
        avatarState.setValue(AvatarState.EMPTY);
    }

    public ProfileViewModel() {
        this(defaultMockScheduler(), () -> true);
    }

    // The mock scheduler completes on the main thread.
    ProfileViewModel(Executor mockScheduler, BooleanSupplier mockSaveSucceeds) {
        this.mockScheduler = mockScheduler;
        this.mockSaveSucceeds = mockSaveSucceeds;
    }

    private static Executor defaultMockScheduler() {
        Handler handler = new Handler(Looper.getMainLooper());
        return action -> handler.postDelayed(action, 350);
    }

    // MainActivity retains this store only for the same verified UUID and epoch.
    private SelfProfile verified;

    SelfProfile selfProfile() { return verified; }

    void initializeVerified(SelfProfile profile) {
        if (cleared) return;
        if (verified == profile) return;
        if (verified != null || name != null) {
            discardPreview();
            draftName = draftBio = null;
        }
        verified = profile;
        name = profile.displayName == null ? "" : profile.displayName;
        bio = profile.bio == null ? "" : profile.bio;
        phase.setValue(Phase.VIEWING);
    }

    void initialize(String mockName, String mockBio) {
        if (name == null) {
            name = mockName;
            bio = mockBio;
        }
    }

    LiveData<Phase> phase() {
        return phase;
    }

    String visibleName() {
        return hasDraft() ? draftName : name;
    }

    String visibleBio() {
        return hasDraft() ? draftBio : bio;
    }

    void edit() {
        if (!hasDraft()) {
            draftName = name;
            draftBio = bio;
            phase.setValue(Phase.EDITING);
        }
    }

    void updateDraft(String nameInput, String bioInput) {
        if (!hasDraft() || phase.getValue() == Phase.SAVING) {
            return;
        }
        draftName = nameInput;
        draftBio = bioInput;
        if (phase.getValue() == Phase.UNSAVED || phase.getValue() == Phase.SAVE_ERROR
                || (phase.getValue() == Phase.INVALID_NAME && hasDisplayName(nameInput))) {
            phase.setValue(Phase.EDITING);
        }
    }

    void cancel() {
        if (hasDraft() && phase.getValue() != Phase.SAVING) {
            discardPreview();
            draftName = draftBio = null;
            phase.setValue(Phase.VIEWING);
        }
    }

    void validateUnsavedDraft() {
        if (hasDraft()) phase.setValue(hasDisplayName(draftName) ? Phase.UNSAVED : Phase.INVALID_NAME);
    }

    void save() {
        if (cleared || verified != null) return;
        if (!hasDraft() || phase.getValue() == Phase.SAVING) {
            return;
        }
        if (!hasDisplayName(draftName)) {
            phase.setValue(Phase.INVALID_NAME);
            return;
        }
        phase.setValue(Phase.SAVING);
        mockScheduler.execute(() -> {
            if (cleared) {
                return;
            }
            if (mockSaveSucceeds.getAsBoolean()) {
                name = draftName.trim();
                bio = draftBio;
                phase.setValue(Phase.SAVED);
            } else {
                phase.setValue(Phase.SAVE_ERROR);
            }
        });
    }

    private boolean hasDraft() {
        return phase.getValue() != Phase.VIEWING && phase.getValue() != Phase.SAVED;
    }

    static boolean hasDisplayName(String value) {
        return value.codePoints().anyMatch(codePoint ->
                !Character.isWhitespace(codePoint) && !Character.isSpaceChar(codePoint));
    }

    @Override
    protected void onCleared() {
        cleared = true;
        verified = null;
        name = bio = null;
        discardPreview();
        decoder.shutdownNow();
        draftName = draftBio = null;
    }
}
