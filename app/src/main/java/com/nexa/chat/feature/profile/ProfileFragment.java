package com.nexa.chat.feature.profile;

import android.os.Bundle;
import com.nexa.chat.feature.privacy.PrivacyModel;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;

import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import com.nexa.chat.R;
import com.nexa.chat.feature.auth.session.ForegroundAuthSession.SelfProfile;

public final class ProfileFragment extends Fragment {
    private final ViewModelProvider.Factory factory;
    private final SelfProfile verified;
    private ProfileMutation transport;
    private PrivacyModel privacy;

    public void bindPrivacy(PrivacyModel model) { privacy = model; }

    private void showPrivacy(View root) {
        if (privacy == null || !privacy.active()) return;
        var setting = privacy.discovery;
        TextView status = root.findViewById(R.id.privacy_state);
        TextView button = root.findViewById(R.id.privacy_action);
        status.setVisibility(View.VISIBLE);
        button.setVisibility(View.VISIBLE);
        setting.events().observe(getViewLifecycleOwner(), state -> {
            Boolean enabled = setting.value();
            String text = getString(R.string.privacy_unavailable);
            if (state == PrivacyModel.State.RETIRED) text = "";
            else if (setting.busy()) text = getString(R.string.privacy_wait);
            else if (enabled != null) {
                text = getString(enabled ? R.string.privacy_visible : R.string.privacy_hidden);
                if (state == PrivacyModel.State.REVIEW) text += " " + getString(R.string.privacy_review);
                if (state == PrivacyModel.State.CONFIRMED) text += " " + getString(R.string.privacy_confirmed);
            }
            status.setText(text);
            button.setEnabled(privacy.active() && !setting.busy());
            button.setText(enabled == null ? R.string.privacy_retry
                    : enabled ? R.string.privacy_disable : R.string.privacy_enable);
            button.setOnClickListener(v -> {
                if (enabled == null) setting.reload();
                else setting.change(!enabled);
            });
        });
        if (setting.events().getValue() == null) setting.reload();
    }

    public static ProfileFragment forVerified(SelfProfile profile, androidx.lifecycle.ViewModelStore store,
            com.nexa.chat.feature.auth.session.ForegroundAuthSession auth, java.util.UUID epoch, String origin) {
        return editable(profile, store, new ProfileHttp(auth, profile.id, epoch, origin));
    }

    static ProfileFragment editable(SelfProfile profile, androidx.lifecycle.ViewModelStore store,
                                    ProfileMutation transport) {
        ProfileFragment fragment = forVerified(profile, store);
        fragment.transport = transport;
        return fragment;
    }
    private final String serverName;
    private final String serverBio;
    private androidx.lifecycle.ViewModelStore sessionStore;

    public static ProfileFragment forVerified(
            SelfProfile profile,
            androidx.lifecycle.ViewModelStore store) {
        return forVerified(profile).useSessionStore(store);
    }

    ProfileFragment useSessionStore(androidx.lifecycle.ViewModelStore store) {
        sessionStore = store;
        return this;
    }

    public ProfileFragment() {
        this(null, null, null);
    }

    ProfileFragment(@Nullable ViewModelProvider.Factory factory) {
        this(factory, null, null);
    }

    public static ProfileFragment forVerified(
            SelfProfile profile) {
        return new ProfileFragment(java.util.Objects.requireNonNull(profile));
    }

    private ProfileFragment(SelfProfile profile) {
        super(R.layout.fragment_profile);
        verified = profile;
        serverName = null;
        serverBio = null;
        factory = null;
    }

    ProfileFragment(@Nullable ViewModelProvider.Factory factory, @Nullable String serverName,
                    @Nullable String serverBio) {
        super(R.layout.fragment_profile);
        verified = null;
        this.serverName = serverName;
        this.serverBio = serverBio;
        this.factory = factory;
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        if (getParentFragment() instanceof com.nexa.chat.feature.home.HomeFragment) {
            view.findViewById(R.id.profile_title).setVisibility(View.GONE);
        }
        androidx.lifecycle.ViewModelStoreOwner owner = sessionStore == null ? this : () -> sessionStore;
        ProfileViewModel model = (factory == null ? new ViewModelProvider(owner)
                : new ViewModelProvider(this, factory)).get(ProfileViewModel.class);
        menuProfile = model;
        boolean mock = verified == null && serverName == null;
        if (mock) {
            model.initialize(getString(R.string.profile_mock_name), "");
        } else {
            if (transport != null) model.bind(verified, transport);
            else if (verified != null) model.initializeVerified(verified);
            else model.initialize(serverName, serverBio);
            bindAvatar(view, model);
            showPrivacy(view);
            ((TextView) view.findViewById(R.id.profile_notice)).setText(
                    transport != null ? R.string.profile_remote_notice
                            : verified != null && !model.selfProfile().profileComplete
                            ? R.string.profile_incomplete_unavailable : R.string.profile_update_unavailable);
            view.findViewById(R.id.profile_settings).setVisibility(View.VISIBLE);
            view.findViewById(R.id.profile_settings).setOnClickListener(v -> showLanguageSettings());
        }
        ViewCompat.setOnApplyWindowInsetsListener(view, (root, insets) -> {
            Insets safeArea = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout() | WindowInsetsCompat.Type.ime());
            boolean embedded = getParentFragment() instanceof com.nexa.chat.feature.home.HomeFragment;
            root.setPadding(safeArea.left, embedded ? 0 : safeArea.top, safeArea.right,
                    embedded ? insets.getInsets(WindowInsetsCompat.Type.ime()).bottom : safeArea.bottom);
            return insets;
        });
        ViewCompat.requestApplyInsets(view);

        TextInputEditText name = view.findViewById(R.id.profile_name);
        TextInputEditText bio = view.findViewById(R.id.profile_bio);
        TextInputLayout nameField = view.findViewById(R.id.profile_name_field);
        TextView feedback = view.findViewById(R.id.profile_feedback);
        View edit = view.findViewById(R.id.profile_edit);
        View save = view.findViewById(R.id.profile_save);
        View cancel = view.findViewById(R.id.profile_cancel);
        View progress = view.findViewById(R.id.profile_progress);

        TextWatcher draftWatcher = new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence text, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence text, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable text) {
                model.updateDraft(name.getText().toString(), bio.getText().toString());
            }
        };
        edit.setOnClickListener(v -> model.edit());
        cancel.setOnClickListener(v -> model.cancel());
        save.setOnClickListener(v -> {
            if (mock) model.save();
            else if (transport != null) model.submit();
            else model.validateUnsavedDraft();
        });

        model.phase().observe(getViewLifecycleOwner(), phase -> {
            // Updating both fields must not overwrite the retained draft during recreation.
            name.removeTextChangedListener(draftWatcher);
            bio.removeTextChangedListener(draftWatcher);
            if (!model.visibleName().contentEquals(name.getText())) {
                name.setText(model.visibleName());
            }
            if (!model.visibleBio().contentEquals(bio.getText())) {
                bio.setText(model.visibleBio());
            }
            name.addTextChangedListener(draftWatcher);
            bio.addTextChangedListener(draftWatcher);

            boolean viewing = phase == ProfileViewModel.Phase.VIEWING
                    || phase == ProfileViewModel.Phase.SAVED;
            boolean saving = phase == ProfileViewModel.Phase.SAVING;
            name.setEnabled(!viewing && !saving);
            bio.setEnabled(!viewing && !saving);
            edit.setVisibility(viewing ? View.VISIBLE : View.GONE);
            cancel.setVisibility(viewing ? View.GONE : View.VISIBLE);
            save.setVisibility(viewing ? View.GONE : View.VISIBLE);
            cancel.setEnabled(!saving);
            save.setEnabled(!saving);
            if (!mock) ((TextView) save).setText(transport == null ? R.string.profile_check_draft
                    : model.needsRefresh() ? R.string.profile_reload : R.string.profile_apply);
            progress.setVisibility(saving ? View.VISIBLE : View.GONE);
            nameField.setError(phase == ProfileViewModel.Phase.INVALID_NAME
                    ? getText(transport == null ? R.string.profile_name_required : R.string.profile_bad_name) : null);

            int message = 0;
            if (phase == ProfileViewModel.Phase.SAVED || phase == ProfileViewModel.Phase.TEXT_SAVED) {
                message = mock ? R.string.profile_saved_mock : R.string.profile_applied;
            } else if (phase == ProfileViewModel.Phase.SAVE_ERROR) {
                message = R.string.profile_save_error;
            } else if (phase == ProfileViewModel.Phase.UPLOADED) {
                message = R.string.profile_uploaded;
            } else if (phase == ProfileViewModel.Phase.UPLOAD_ERROR) {
                message = R.string.profile_upload_error;
            } else if (phase == ProfileViewModel.Phase.UNSAVED) {
                message = R.string.profile_update_unavailable;
            } else if (saving) {
                message = mock ? R.string.profile_saving : R.string.profile_wait;
            } else if (phase == ProfileViewModel.Phase.INVALID_BIO) {
                message = R.string.profile_bad_bio;
            } else if (phase == ProfileViewModel.Phase.NETWORK) {
                message = R.string.profile_network;
            } else if (phase == ProfileViewModel.Phase.CONFLICT) {
                message = R.string.profile_conflict;
            } else if (phase == ProfileViewModel.Phase.INVALID_EDIT) {
                message = R.string.profile_invalid;
            } else if (phase == ProfileViewModel.Phase.UNCHANGED) {
                message = R.string.profile_unchanged;
            } else if (phase == ProfileViewModel.Phase.REVIEW) {
                message = R.string.profile_review;
            }
            feedback.setVisibility(message == 0 ? View.GONE : View.VISIBLE);
            if (message != 0) {
                feedback.setText(message);
            }
        });
    }
    private void bindAvatar(View root, ProfileViewModel model) {
        var image = (android.widget.ImageView) root.findViewById(R.id.profile_avatar);
        View choose = root.findViewById(R.id.profile_choose_avatar);
        TextView status = root.findViewById(R.id.profile_avatar_status);
        var resolver = requireContext().getApplicationContext().getContentResolver();
        var picker = requireActivity().getActivityResultRegistry().register(
                model.pickerKey, getViewLifecycleOwner(),
                new androidx.activity.result.contract.ActivityResultContracts.GetContent(),
                uri -> model.selectAvatar(resolver, uri));
        choose.setOnClickListener(v -> {
            try {
                picker.launch("image/*");
            } catch (android.content.ActivityNotFoundException unavailable) {
                model.finishPreview(model.beginPreview(), null);
            }
        });
        View upload = root.findViewById(R.id.profile_upload_avatar);
        upload.setOnClickListener(v -> model.uploadAvatar());
        Runnable updateActions = () -> {
            var phase = model.phase().getValue();
            choose.setVisibility(phase == ProfileViewModel.Phase.VIEWING ? View.GONE : View.VISIBLE);
            choose.setEnabled(phase != ProfileViewModel.Phase.SAVING
                    && model.avatarState().getValue() != ProfileViewModel.AvatarState.LOADING);
            upload.setVisibility(transport instanceof AvatarRemote && model.preview() != null
                    && phase != ProfileViewModel.Phase.SAVED ? View.VISIBLE : View.GONE);
            upload.setEnabled(model.canUpload());
        };
        model.phase().observe(getViewLifecycleOwner(), phase -> updateActions.run());
        var tint = image.getImageTintList();
        int padding = image.getPaddingLeft();
        model.avatarState().observe(getViewLifecycleOwner(), state -> {
            boolean ready = model.preview() != null;
            var bitmap = ready ? model.preview() : model.storedAvatar();
            int inset = bitmap != null ? 0 : padding;
            image.setPadding(inset, inset, inset, inset);
            image.setImageTintList(bitmap != null ? null : tint);
            if (bitmap != null) image.setImageBitmap(bitmap);
            else image.setImageResource(R.drawable.ic_home_profile);
            image.setContentDescription(getText(ready ? R.string.profile_local_avatar
                    : bitmap != null ? R.string.profile_stored_avatar : R.string.profile_avatar_preview));
            updateActions.run();
            if (state == ProfileViewModel.AvatarState.EMPTY && model.avatarReadFailed()) {
                status.setVisibility(View.VISIBLE);
                status.setText(R.string.profile_read_failed);
                return;
            }
            status.setVisibility(state == ProfileViewModel.AvatarState.EMPTY ? View.GONE : View.VISIBLE);
            if (state == ProfileViewModel.AvatarState.ERROR) status.setText(ready
                    ? R.string.profile_image_replacement_error : R.string.profile_image_error);
            else if (state == ProfileViewModel.AvatarState.LOADING) status.setText(R.string.profile_image_loading);
            else status.setText(R.string.profile_local_avatar);
        });
    }

    private ProfileViewModel menuProfile;

    public void bindMenuIdentity(TextView name, android.widget.ImageView image) {
        if (menuProfile == null || verified == null) return;
        var info = menuProfile.selfProfile();
        if (info != null && info.displayName != null && !info.displayName.trim().isEmpty())
            name.setText(info.displayName);
        var avatar = menuProfile.storedAvatar();
        if (avatar != null && !avatar.isRecycled()) {
            image.setImageTintList(null);
            image.setPadding(0, 0, 0, 0);
            image.setImageBitmap(avatar);
        }
    }

    public androidx.appcompat.app.AlertDialog showLanguageSettings() {
        var labels = new CharSequence[] {getText(R.string.profile_language_en),
                getText(R.string.profile_language_vi), getText(R.string.profile_language_system)};
        var locales = androidx.appcompat.app.AppCompatDelegate.getApplicationLocales();
        int selected = locales.isEmpty() ? 2 : "vi".equals(locales.get(0).getLanguage()) ? 1 : 0;
        return new com.google.android.material.dialog.MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.profile_language_title)
                .setSingleChoiceItems(labels, selected, (dialog, index) -> {
                    dialog.dismiss();
                    androidx.appcompat.app.AppCompatDelegate.setApplicationLocales(
                            androidx.core.os.LocaleListCompat.forLanguageTags(
                                    index == 2 ? "" : index == 0 ? "en" : "vi"));
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }
}
