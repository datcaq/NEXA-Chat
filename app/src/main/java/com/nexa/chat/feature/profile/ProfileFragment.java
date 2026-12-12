package com.nexa.chat.feature.profile;

import android.os.Bundle;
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

public final class ProfileFragment extends Fragment {
    private final ViewModelProvider.Factory factory;
    private final String serverName;
    private final String serverBio;
    private androidx.lifecycle.ViewModelStore sessionStore;

    public static ProfileFragment forVerified(
            com.nexa.chat.feature.auth.session.ForegroundAuthSession.SelfProfile profile,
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
            com.nexa.chat.feature.auth.session.ForegroundAuthSession.SelfProfile profile) {
        return new ProfileFragment(null, profile.displayName, profile.bio);
    }

    ProfileFragment(@Nullable ViewModelProvider.Factory factory, @Nullable String serverName,
                    @Nullable String serverBio) {
        super(R.layout.fragment_profile);
        this.serverName = serverName;
        this.serverBio = serverBio;
        this.factory = factory;
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        androidx.lifecycle.ViewModelStoreOwner owner = sessionStore == null ? this : () -> sessionStore;
        ProfileViewModel model = (factory == null ? new ViewModelProvider(owner)
                : new ViewModelProvider(this, factory)).get(ProfileViewModel.class);
        if (serverName == null) {
            model.initialize(getString(R.string.profile_mock_name), "");
        } else {
            model.initialize(serverName, serverBio);
            ((TextView) view.findViewById(R.id.profile_notice)).setText(R.string.profile_update_unavailable);
            view.findViewById(R.id.profile_settings).setVisibility(View.VISIBLE);
            view.findViewById(R.id.profile_settings).setOnClickListener(v -> showLanguageSettings());
        }
        ViewCompat.setOnApplyWindowInsetsListener(view, (root, insets) -> {
            Insets safeArea = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout() | WindowInsetsCompat.Type.ime());
            root.setPadding(safeArea.left, safeArea.top, safeArea.right, safeArea.bottom);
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
            if (serverName == null) model.save();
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
            if (serverName != null) ((TextView) save).setText(R.string.profile_check_draft);
            progress.setVisibility(saving ? View.VISIBLE : View.GONE);
            nameField.setError(phase == ProfileViewModel.Phase.INVALID_NAME
                    ? getText(R.string.profile_name_required) : null);

            int message = 0;
            if (phase == ProfileViewModel.Phase.SAVED) {
                message = R.string.profile_saved_mock;
            } else if (phase == ProfileViewModel.Phase.SAVE_ERROR) {
                message = R.string.profile_save_error;
            } else if (phase == ProfileViewModel.Phase.UNSAVED) {
                message = R.string.profile_update_unavailable;
            } else if (saving) {
                message = R.string.profile_saving;
            }
            feedback.setVisibility(message == 0 ? View.GONE : View.VISIBLE);
            if (message != 0) {
                feedback.setText(message);
            }
        });
    }
    androidx.appcompat.app.AlertDialog showLanguageSettings() {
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
