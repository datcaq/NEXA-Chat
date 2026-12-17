package com.nexa.chat.feature.contacts;

import android.view.View;
import androidx.lifecycle.LifecycleOwner;
import androidx.lifecycle.Observer;
import com.nexa.chat.feature.privacy.PrivacyModel;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.nexa.chat.R;
import java.util.UUID;
import java.util.function.Consumer;

final class FriendshipViews {
    private final View root;
    private final FriendshipWorkflow workflow;
    private final Consumer<UUID> messageFriend;
    private boolean closed;
    private PrivacyModel privacy;
    private LifecycleOwner owner;
    private androidx.appcompat.app.AlertDialog confirmation;

    void bindPrivacy(PrivacyModel model, LifecycleOwner owner) {
        this.privacy = model;
        this.owner = owner;
    }

    FriendshipViews(View root, FriendshipWorkflow workflow, Consumer<UUID> messageFriend) {
        this.root = root;
        this.workflow = workflow;
        this.messageFriend = messageFriend;
        root.findViewById(R.id.contacts_friend_refresh).setOnClickListener(v -> {
            if (workflow.state() == FriendshipWorkflow.State.READY) workflow.refresh();
            else workflow.retry();
        });
    }

    void render(boolean sentTab) {
        var state = workflow.state();
        boolean ready = state == FriendshipWorkflow.State.READY;
        TextView friendStatus = root.findViewById(R.id.contacts_friend_status);
        TextView inboxStatus = root.findViewById(R.id.contacts_invitation_status);
        LinearLayout friends = root.findViewById(R.id.contacts_friend_rows);
        LinearLayout inbox = root.findViewById(R.id.contacts_inbox_rows);
        MaterialButton refresh = root.findViewById(R.id.contacts_friend_refresh);
        friends.removeAllViews();
        inbox.removeAllViews();

        int status;
        switch (state) {
            case LOADING: status = R.string.contacts_friend_loading; break;
            case SAVING: status = R.string.contacts_friend_saving; break;
            case EXPIRED: status = R.string.contacts_session_expired; break;
            case RATE_LIMITED: status = R.string.contacts_rate_limited; break;
            case ACTION_ERROR: status = R.string.contacts_friend_action_error; break;
            case LOAD_ERROR: status = R.string.contacts_friend_load_error; break;
            default: status = R.string.contacts_friends_unavailable;
        }
        friendStatus.setText(ready ? R.string.contacts_friends_empty : status);
        friendStatus.setVisibility(ready && !workflow.friends().isEmpty() ? View.GONE : View.VISIBLE);
        inboxStatus.setText(sentTab ? R.string.contacts_sent_unavailable
                : ready ? R.string.contacts_inbox_empty
                : state == FriendshipWorkflow.State.UNAVAILABLE ? R.string.contacts_received_unavailable : status);
        inboxStatus.setVisibility(!sentTab && ready && !workflow.inbox().isEmpty() ? View.GONE : View.VISIBLE);
        boolean retry = state == FriendshipWorkflow.State.LOAD_ERROR
                || state == FriendshipWorkflow.State.ACTION_ERROR || state == FriendshipWorkflow.State.RATE_LIMITED;
        refresh.setText(retry ? R.string.contacts_friend_retry : R.string.contacts_friend_refresh);
        refresh.setVisibility(ready || retry ? View.VISIBLE : View.GONE);

        LinearLayout managed = root.findViewById(R.id.contacts_outgoing_blocks);
        managed.removeAllViews();
        if (privacy != null) for (var setting : privacy.outgoing()) {
            MaterialButton manage = new MaterialButton(root.getContext());
            manage.setText(root.getResources().getString(R.string.block_manage, setting.label));
            manage.setOnClickListener(v -> {
                if (closed || !privacy.active()) return;
                closeProfile();
                profile = new MaterialAlertDialogBuilder(root.getContext()).setTitle(setting.label)
                        .setMessage(R.string.privacy_wait)
                        .setNegativeButton(android.R.string.cancel, null)
                        .setNeutralButton(R.string.privacy_retry, null).show();
                bindBlock(setting, false);
            });
            managed.addView(manage);
        }
        if (!ready) return;
        for (var friend : workflow.friends()) {
            LinearLayout row = personRow(friends, friend.displayName);
            button(row, R.string.contacts_friend_profile, () -> showProfile(friend));
        }
        if (!sentTab) for (var invitation : workflow.inbox()) {
            LinearLayout row = personRow(inbox, invitation.sender.displayName);
            TextView statusView = new TextView(root.getContext());
            statusView.setText(R.string.contacts_invitation_pending);
            row.addView(statusView);
            button(row, R.string.contacts_friend_accept,
                    () -> workflow.respond(invitation.id, FriendshipRepository.Response.ACCEPT));
            button(row, R.string.contacts_friend_reject,
                    () -> workflow.respond(invitation.id, FriendshipRepository.Response.REJECT));
        }
    }

    private LinearLayout personRow(LinearLayout parent, String name) {
        LinearLayout row = new LinearLayout(root.getContext());
        row.setOrientation(LinearLayout.VERTICAL);
        int spacing = Math.round(8 * root.getResources().getDisplayMetrics().density);
        int size = spacing * 6;
        row.setPadding(2 * spacing, 2 * spacing, 2 * spacing, 2 * spacing);
        row.setBackgroundResource(R.drawable.nx_tile);
        var params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = spacing;
        row.setLayoutParams(params);
        row.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
        ImageView avatar = new ImageView(root.getContext());
        avatar.setImageResource(R.drawable.ic_home_profile);
        avatar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        avatar.setBackgroundResource(R.drawable.nx_circle);
        avatar.setPadding(spacing, spacing, spacing, spacing);
        avatar.setImageTintList(android.content.res.ColorStateList.valueOf(
                root.getContext().getColor(R.color.home_accent)));
        row.addView(avatar, new LinearLayout.LayoutParams(size, size));
        TextView label = new TextView(root.getContext());
        label.setText(name);
        label.setTextAppearance(com.google.android.material.R.style.TextAppearance_MaterialComponents_Subtitle1);
        label.setPadding(0, spacing, 0, spacing);
        label.setTextColor(root.getContext().getColor(R.color.home_text));
        label.setGravity(android.view.Gravity.CENTER);
        row.addView(label, new LinearLayout.LayoutParams(-1, -2));
        parent.addView(row);
        return row;
    }

    private void button(LinearLayout parent, int label, Runnable action) {
        MaterialButton button = new MaterialButton(root.getContext());
        button.setText(label);
        button.setAllCaps(false);
        if (label == R.string.contacts_friend_reject) {
            button.setBackgroundTintList(android.content.res.ColorStateList.valueOf(
                    root.getContext().getColor(R.color.nx_field)));
            button.setTextColor(root.getContext().getColorStateList(R.color.nx_action_label));
        }
        button.setOnClickListener(v -> action.run());
        parent.addView(button, new LinearLayout.LayoutParams(-2, -2));
    }

    private androidx.appcompat.app.AlertDialog profile;

    private void showProfile(FriendshipRepository.Person friend) {
        if (closed || !workflow.canMessage(friend.id)) return;
        closeProfile();
        var setting = privacy == null ? null : privacy.friend(friend.id, friend.displayName);
        if (privacy != null && setting == null) return;
        var builder = new MaterialAlertDialogBuilder(root.getContext())
                .setTitle(friend.displayName)
                .setIcon(R.drawable.ic_home_profile)
                .setPositiveButton(R.string.contacts_direct_message, (dialog, which) -> {
                    if (closed || profile != dialog || messageFriend == null
                            || !workflow.canMessage(friend.id)
                            || setting != null && (!privacy.active() || setting.busy()
                            || !Boolean.FALSE.equals(setting.value()) || setting.intent() != null)) return;
                    closeProfile();
                    messageFriend.accept(friend.id);
                })
                .setNegativeButton(android.R.string.cancel, null);
        if (messageFriend == null) builder.setMessage(R.string.contacts_direct_unavailable);
        if (setting != null) builder.setMessage(R.string.privacy_wait)
                .setNeutralButton(R.string.privacy_retry, null);
        profile = builder.show();
        profile.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setEnabled(messageFriend != null);
        if (setting != null) bindBlock(setting, true);
    }

    private void bindBlock(PrivacyModel.Setting setting, boolean fromFriend) {
        var dialog = profile;
        var action = dialog.getButton(android.content.DialogInterface.BUTTON_NEUTRAL);
        var direct = dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE);
        Observer<PrivacyModel.State> render = state -> {
            if (profile != dialog || closed) return;
            if (!privacy.active()) {
                closeProfile();
                return;
            }
            Boolean blocked = setting.value();
            if (fromFriend) direct.setEnabled(messageFriend != null && !setting.busy()
                    && Boolean.FALSE.equals(blocked) && setting.intent() == null
                    && workflow.canMessage(setting.peer));
            String message = root.getResources().getString(setting.busy() ? R.string.privacy_wait
                    : blocked == null ? R.string.privacy_unavailable
                    : blocked ? R.string.block_active : R.string.block_inactive);
            if (state == PrivacyModel.State.REVIEW) message += " " + root.getResources().getString(R.string.privacy_review);
            dialog.setMessage(message);
            action.setEnabled(!setting.busy() && (blocked == null || blocked
                    || fromFriend && workflow.canMessage(setting.peer)));
            action.setText(blocked == null ? R.string.privacy_retry
                    : blocked ? R.string.unblock_action : R.string.block_action);
            action.setOnClickListener(v -> {
                if (closed || profile != dialog || setting.busy() || !privacy.active()) return;
                if (blocked == null) {
                    setting.reload();
                    return;
                }
                if (confirmation != null && confirmation.isShowing()) return;
                confirmation = new MaterialAlertDialogBuilder(root.getContext())
                        .setTitle(setting.label)
                        .setMessage(blocked ? R.string.unblock_confirm : R.string.block_confirm)
                        .setNegativeButton(android.R.string.cancel, null)
                        .setPositiveButton(blocked ? R.string.unblock_action : R.string.block_action,
                                (confirm, which) -> {
                                    if (!closed && profile == dialog && dialog.isShowing()
                                            && (blocked || fromFriend && workflow.canMessage(setting.peer)))
                                        setting.change(!blocked);
                                }).show();
            });
        };
        dialog.setOnDismissListener(ignored -> {
            setting.events().removeObserver(render);
            if (profile == dialog) profile = null;
        });
        setting.reload();
        setting.events().observe(owner, render);
    }

    void close() {
        closed = true;
        closeProfile();
    }

    void closeProfile() {
        if (confirmation != null) confirmation.dismiss();
        confirmation = null;
        if (profile != null) {
            profile.dismiss();
            profile = null;
        }
    }
}
