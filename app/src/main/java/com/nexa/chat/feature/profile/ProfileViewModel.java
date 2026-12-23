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
    enum Phase { VIEWING, EDITING, INVALID_NAME, UNSAVED, SAVING, SAVE_ERROR, SAVED, INVALID_BIO, CONFLICT, NETWORK, REVIEW, INVALID_EDIT, UNCHANGED, TEXT_SAVED, UPLOADED, UPLOAD_ERROR }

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
    private Bitmap stored;
    private Runnable cancelRead;
    private int readGeneration;
    private boolean readFailed;

    Bitmap storedAvatar() { return stored; }
    boolean avatarReadFailed() { return readFailed; }

    private void clearStored() {
        readGeneration++;
        if (cancelRead != null) cancelRead.run();
        cancelRead = null;
        stored = null;
        readFailed = false;
    }

    private void refreshAvatar() {
        clearStored();
        avatarState.setValue(avatarState.getValue());
        if (!(remote instanceof AvatarRemote) || verified == null
                || !AvatarRemote.PATH.equals(verified.avatarUrl) || !remote.current(verified.id)) return;
        int ticket = readGeneration;
        cancelRead = ((AvatarRemote) remote).retrieve(verified, (available, image) -> {
            if (cleared || ticket != readGeneration || !remote.current(verified.id)) return;
            stored = available ? image : null;
            readFailed = !available;
            avatarState.setValue(avatarState.getValue());
        });
    }

    boolean canUpload() {
        return !cleared && remote instanceof AvatarRemote && verified != null && remote.current(verified.id)
                && preview != null && !refreshRequired && hasDraft() && phase.getValue() != Phase.SAVING
                && avatarState.getValue() != AvatarState.LOADING;
    }

    void uploadAvatar() {
        if (!canUpload()) return;
        int ticket = ++requestId;
        Bitmap selected = preview;
        SelfProfile base = verified;
        Handler main = new Handler(Looper.getMainLooper());
        phase.setValue(Phase.SAVING);
        if (!pending(ticket, base)) return;
        var encoding = decoder.submit(() -> {
            try {
                AvatarUpload image = AvatarUpload.encode(selected);
                main.post(() -> {
                    if (!pending(ticket, base)) return;
                    Runnable cancel = ((AvatarRemote) remote).upload(base, image, (result, updated) -> {
                        if (!pending(ticket, base)) return;
                        requestId++;
                        cancelRequest = null;
                        if (result == ProfileMutation.Result.INVALID) {
                            phase.setValue(Phase.UPLOAD_ERROR);
                        } else if (result != ProfileMutation.Result.OK || updated == null
                                || !base.id.equals(updated.id) || updated.version != base.version + 1
                                || !AvatarRemote.PATH.equals(updated.avatarUrl)) {
                            refreshRequired = true;
                            phase.setValue(result == ProfileMutation.Result.CONFLICT ? Phase.CONFLICT : Phase.NETWORK);
                        } else {
                            verified = updated;
                            name = updated.displayName == null ? "" : updated.displayName;
                            bio = updated.bio == null ? "" : updated.bio;
                            refreshAvatar();
                            discardPreview();
                            phase.setValue(Phase.UPLOADED);
                        }
                    });
                    if (ticket == requestId) cancelRequest = cancel;
                    else cancel.run();
                });
            } catch (java.io.IOException | RuntimeException invalid) {
                main.post(() -> {
                    if (pending(ticket, base)) {
                        cancelRequest = null;
                        phase.setValue(Phase.UPLOAD_ERROR);
                    }
                });
            }
        });
        cancelRequest = () -> encoding.cancel(true);
    }

    private boolean pending(int ticket, SelfProfile base) {
        return !cleared && ticket == requestId && verified == base && remote.current(base.id);
    }

    LiveData<AvatarState> avatarState() { return avatarState; }
    Bitmap preview() { return preview; }

    void selectAvatar(ContentResolver resolver, Uri uri) {
        if (!hasDraft() || cleared || uri == null || phase.getValue() == Phase.SAVING) return;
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

    private ProfileMutation remote;
    private Runnable cancelRequest;
    private boolean refreshRequired;
    private int requestId;

    void bind(SelfProfile profile, ProfileMutation transport) {
        if (cleared || !transport.current(profile.id)) return;
        // The store already belongs to this exact login and epoch. Never roll back
        // a PATCH result to the older login GET on reattachment.
        if (remote != null && remote.current(profile.id)) return;
        retireRequest();
        remote = transport;
        initializeVerified(profile);
        refreshAvatar();
    }

    private void retireRequest() {
        clearStored();
        requestId++;
        if (cancelRequest != null) cancelRequest.run();
        cancelRequest = null;
        refreshRequired = false;
    }

    boolean needsRefresh() { return refreshRequired; }

    void submit() {
        if (cleared || verified == null || remote == null || !remote.current(verified.id)
                || !hasDraft() || phase.getValue() == Phase.SAVING) return;
        SelfProfile base = verified;
        var delta = ProfileMutation.changes(base, draftName, draftBio);
        boolean refresh = refreshRequired;
        if (!refresh) {
            if (delta.has("displayName") && !ProfileMutation.valid(ProfileMutation.stripName(draftName), true)) {
                phase.setValue(Phase.INVALID_NAME);
                return;
            }
            if (!ProfileMutation.valid(draftBio, false)) {
                phase.setValue(Phase.INVALID_BIO);
                return;
            }
            if (delta.size() == 1) {
                phase.setValue(Phase.UNCHANGED);
                return;
            }
        }
        int ticket = ++requestId;
        phase.setValue(Phase.SAVING);
        if (cleared || ticket != requestId || !remote.current(base.id)) return;
        Runnable cancel = remote.submit(refresh ? null : delta, (result, updated) -> {
            if (cleared || ticket != requestId || !remote.current(base.id)) return;
            requestId++;
            cancelRequest = null;
            refreshRequired = true;
            if (result == ProfileMutation.Result.CONFLICT) {
                phase.setValue(Phase.CONFLICT);
            } else if (result == ProfileMutation.Result.INVALID) {
                refreshRequired = refresh;
                phase.setValue(Phase.INVALID_EDIT);
            } else if (result != ProfileMutation.Result.OK || updated == null || !base.id.equals(updated.id)
                    || updated.version < base.version || (!refresh && updated.version != base.version + 1)) {
                phase.setValue(Phase.NETWORK);
            } else {
                refreshRequired = false;
                verified = updated;
                name = updated.displayName == null ? "" : updated.displayName;
                bio = updated.bio == null ? "" : updated.bio;
                if (refresh) {
                    refreshAvatar();
                    if (!delta.has("displayName")) draftName = name;
                    if (!delta.has("bio")) draftBio = bio;
                    phase.setValue(Phase.REVIEW);
                } else if (preview != null || avatarState.getValue() == AvatarState.LOADING) {
                    draftName = name;
                    draftBio = bio;
                    phase.setValue(Phase.TEXT_SAVED);
                } else {
                    draftName = draftBio = null;
                    phase.setValue(Phase.SAVED);
                }
            }
        });
        if (ticket == requestId) cancelRequest = cancel;
        else cancel.run();
    }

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
        if (phase.getValue() == Phase.TEXT_SAVED || phase.getValue() == Phase.UPLOADED || phase.getValue() == Phase.INVALID_BIO || phase.getValue() == Phase.INVALID_EDIT
                || phase.getValue() == Phase.UNCHANGED || phase.getValue() == Phase.UNSAVED || phase.getValue() == Phase.SAVE_ERROR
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
        retireRequest();
        remote = null;
        verified = null;
        name = bio = null;
        discardPreview();
        decoder.shutdownNow();
        draftName = draftBio = null;
    }
}
