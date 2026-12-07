package com.nexa.chat.feature.contacts;

import android.view.View;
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
        int size = spacing * 5;
        row.setPadding(0, spacing, 0, spacing);
        ImageView avatar = new ImageView(root.getContext());
        avatar.setImageResource(R.drawable.ic_home_profile);
        avatar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(avatar, new LinearLayout.LayoutParams(size, size));
        TextView label = new TextView(root.getContext());
        label.setText(name);
        label.setTextAppearance(com.google.android.material.R.style.TextAppearance_MaterialComponents_Subtitle1);
        row.addView(label);
        parent.addView(row);
        return row;
    }

    private void button(LinearLayout parent, int label, Runnable action) {
        MaterialButton button = new MaterialButton(root.getContext());
        button.setText(label);
        button.setAllCaps(false);
        button.setOnClickListener(v -> action.run());
        parent.addView(button, new LinearLayout.LayoutParams(-2, -2));
    }

    private androidx.appcompat.app.AlertDialog profile;

    private void showProfile(FriendshipRepository.Person friend) {
        if (closed || !workflow.canMessage(friend.id)) return;
        closeProfile();
        var builder = new MaterialAlertDialogBuilder(root.getContext())
                .setTitle(friend.displayName)
                .setIcon(R.drawable.ic_home_profile)
                .setPositiveButton(R.string.contacts_direct_message, (dialog, which) -> {
                    if (closed || profile != dialog || messageFriend == null
                            || !workflow.canMessage(friend.id)) return;
                    closeProfile();
                    messageFriend.accept(friend.id);
                })
                .setNegativeButton(android.R.string.cancel, null);
        if (messageFriend == null) builder.setMessage(R.string.contacts_direct_unavailable);
        profile = builder.show();
        profile.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setEnabled(messageFriend != null);
    }

    void close() {
        closed = true;
        closeProfile();
    }

    void closeProfile() {
        if (profile != null) {
            profile.dismiss();
            profile = null;
        }
    }
}
