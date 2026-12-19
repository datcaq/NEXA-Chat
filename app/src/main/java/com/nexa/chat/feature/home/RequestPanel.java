package com.nexa.chat.feature.home;

import android.text.InputType;
import android.view.View;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import androidx.appcompat.app.AlertDialog;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.nexa.chat.R;
import com.nexa.chat.feature.messaging.v4.MessagingContract.Request;
import com.nexa.chat.feature.messaging.v4.MessagingRepository;
import java.time.Instant;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

/** Presentation only. Never infer a sender profile, consent, or Requests capability from Archive. */
final class RequestPanel {
    /** Only disclosed fields from an authorized projection, tied to the exact immutable request. */
    static final class Preview {
        final Request row;
        final String name, text;
        final Instant sent;
        final Runnable block;

        Preview(Request row, String name, String text, Instant sent, Runnable block) {
            this.row = row;
            this.name = name;
            this.text = text;
            this.sent = sent;
            this.block = block;
        }
    }

    private final HomeFragment host;
    private final BooleanSupplier current;
    private AlertDialog dialog;
    private TextView badge;
    private EditText draft;
    private MessagingRepository repository;
    private Function<Request, Preview> preview;
    private Runnable reload;
    private boolean failed;
    private boolean pendingPair;
    private Instant declinedAt;

    RequestPanel(HomeFragment host, BooleanSupplier current) {
        this.host = host;
        this.current = current;
    }

    // Called on the UI thread only by a verified Requests owner. The public runtime has none yet.
    void present(MessagingRepository repository, Function<Request, Preview> preview, Runnable reload, boolean failed) {
        if (!live()) { clear(); return; }
        this.repository = repository;
        this.preview = preview;
        this.reload = reload;
        this.failed = failed;
        refreshBadge();
        if (dialog != null) open();
    }

    /** Optional pair-specific restrictions supplied by an authorized recipient selection. */
    void introductionState(boolean pendingEitherWay, Instant declined) {
        if (!live()) return;
        pendingPair = pendingEitherWay;
        declinedAt = declined;
    }

    void addMenuEntry(AccountMenu menu) {
        var row = menu.row(R.drawable.ic_home_messages, R.string.v4_requests, null, host::openRequests);
        row.setId(R.id.menu_requests);
        badge = menu.text("", 14, R.color.home_accent);
        badge.setId(R.id.requests_badge);
        badge.setPadding(menu.dp(6), 0, menu.dp(6), 0);
        row.addView(badge, row.getChildCount() - 1, new LinearLayout.LayoutParams(-2, -2));
        refreshBadge();
    }

    private boolean live() {
        return host.isAdded() && host.getView() != null && current.getAsBoolean();
    }

    private Integer count() {
        return live() && !failed && repository != null && preview != null ? repository.unreadRequests() : null;
    }

    private void refreshBadge() {
        if (badge == null && host.getView() != null) badge = host.getView().findViewById(R.id.requests_badge);
        if (badge == null) return;
        Integer unread = count();
        if (unread != null && unread > 0) for (Request row : repository.requests()) {
            if (row.unread && disclosed(row) == null) { unread = null; break; }
        }
        boolean visible = unread != null && unread > 0;
        badge.setVisibility(visible ? View.VISIBLE : View.GONE);
        badge.setText(visible ? unread > 99 ? host.getString(R.string.p1_unread_limit) : Integer.toString(unread) : "");
        badge.setContentDescription(visible ? host.getString(R.string.inbox_unread_number, unread) : null);
    }

    void clear() {
        dismiss();
        repository = null;
        preview = null;
        reload = null;
        failed = false;
        refreshBadge();
        pendingPair = false;
        declinedAt = null;
        badge = null;
    }

    private void dismiss() {
        if (draft != null) draft.getText().clear();
        draft = null;
        if (dialog != null) dialog.dismiss();
        dialog = null;
    }

    private AccountMenu page(int title, boolean child) {
        dismiss();
        var frame = new FrameLayout(host.requireContext());
        var page = new AccountMenu(host, frame);
        var box = new MaterialAlertDialogBuilder(host.requireContext())
                .setTitle(title).setView(frame).setNegativeButton(android.R.string.cancel, null).create();
        dialog = box;
        box.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        box.setOnDismissListener(d -> {
            if (dialog != box) return;
            dialog = null;
            if (draft != null) draft.getText().clear();
            draft = null;
            if (child && live() && host.isResumed()) open();
        });
        box.show();
        return page;
    }

    private void note(AccountMenu page, CharSequence value) {
        var label = page.text(value, 15, R.color.home_secondary);
        label.setPadding(page.dp(6), page.dp(8), page.dp(6), page.dp(8));
        label.setSaveEnabled(false);
        page.content.addView(label);
    }

    private MaterialButton action(AccountMenu page, int label, int id, Runnable click) {
        var button = new MaterialButton(host.requireContext());
        button.setText(label);
        button.setAllCaps(false);
        button.setId(id);
        button.setEnabled(click != null);
        AlertDialog owner = dialog;
        button.setOnClickListener(v -> {
            if (click != null && owner == dialog && owner.isShowing() && live() && host.isResumed()) click.run();
        });
        page.content.addView(button, -1, -2);
        return button;
    }

    void open() {
        if (!live()) { clear(); return; }
        refreshBadge();
        var page = page(R.string.v4_requests, false);
        if (repository == null || preview == null) {
            note(page, host.getText(R.string.requests_off));
        } else if (failed) {
            note(page, host.getText(R.string.requests_error));
            action(page, R.string.auth_retry, R.id.requests_retry, reload);
        } else if (count() == null) {
            var progress = new ProgressBar(host.requireContext());
            progress.setContentDescription(host.getText(R.string.auth_loading));
            page.content.addView(progress);
        } else {
            boolean empty = true;
            for (Request row : repository.requests()) {
                Preview entry = disclosed(row);
                if (entry == null) continue;
                empty = false;
                var label = action(page, R.string.v4_requests, View.NO_ID, () -> details(row));
                label.setText(entry.name);
                if (row.unread) label.setTypeface(null, android.graphics.Typeface.BOLD);
                note(page, entry.text);
            }
            if (empty) note(page, host.getText(R.string.v4_no_requests));
        }
        note(page, host.getText(R.string.requests_policy));
        action(page, R.string.requests_compose, R.id.requests_compose, this::compose);
    }

    private Preview authorized(Request row) {
        if (count() == null || !repository.requests().contains(row)) return null;
        return disclosed(row);
    }

    private Preview disclosed(Request row) {
        Preview entry = preview.apply(row);
        if (entry == null || entry.row != row || entry.sent == null || entry.name == null
                || entry.text == null || !RequestPolicy.hasText(entry.name) || !RequestPolicy.hasText(entry.text))
            return null;
        return entry;
    }

    private void details(Request row) {
        Preview entry = authorized(row);
        if (entry == null) { open(); return; }
        var page = page(R.string.v4_requests, true);
        page.content.addView(page.text(entry.name, 19, R.color.home_text));
        note(page, entry.text);
        var state = RequestPolicy.state(row.status, entry.sent, Instant.now());
        note(page, host.getText(state == RequestPolicy.State.EXPIRED ? R.string.requests_expired
                : state == RequestPolicy.State.ACCEPTED ? R.string.requests_accepted
                : state == RequestPolicy.State.DECLINED ? R.string.requests_declined : R.string.requests_pending));
        if (state == RequestPolicy.State.PENDING) {
            action(page, R.string.contacts_friend_accept, R.id.requests_accept, () -> decide(row, true));
            action(page, R.string.contacts_friend_reject, R.id.requests_decline, () -> decide(row, false));
        }
        action(page, R.string.block_action, R.id.requests_block, entry.block == null ? null : () -> {
            var confirm = page(R.string.block_action, true);
            note(confirm, host.getText(R.string.block_confirm));
            action(confirm, R.string.block_action, R.id.requests_block, () -> {
                Preview latest = authorized(row);
                dismiss();
                if (latest != null && latest.block != null) latest.block.run();
            });
        });
    }

    private void decide(Request row, boolean accept) {
        Preview latest = authorized(row);
        if (latest == null || RequestPolicy.state(row.status, latest.sent, Instant.now())
                != RequestPolicy.State.PENDING) { open(); return; }
        // Submission grants nothing. Wait for a verified replacement before showing any outcome.
        if (repository.decide(row.id, accept)) dismiss();
        else {
            var page = page(R.string.v4_requests, true);
            note(page, host.getText(R.string.requests_error));
            action(page, R.string.auth_retry, R.id.requests_retry, reload);
        }
    }

    private void compose() {
        var page = page(R.string.requests_compose, true);
        note(page, host.getText(R.string.requests_policy));
        if (!RequestPolicy.mayIntroduce(live(), pendingPair, declinedAt, Instant.now())) {
            note(page, host.getText(pendingPair ? R.string.requests_pending : R.string.requests_declined));
            return;
        }
        draft = new EditText(host.requireContext());
        draft.setId(R.id.requests_text);
        draft.setHint(R.string.requests_text);
        draft.setMinLines(3);
        draft.setGravity(android.view.Gravity.TOP | android.view.Gravity.START);
        draft.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        draft.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        draft.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        draft.setSaveEnabled(false);
        page.content.addView(draft, -1, -2);
        note(page, host.getText(R.string.requests_off));
        // The existing REQUEST command has no introductory text field. Never silently discard text.
        action(page, R.string.messaging_send, R.id.requests_send, null);
    }
}
