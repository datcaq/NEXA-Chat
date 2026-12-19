package com.nexa.chat.feature.home;

import android.graphics.Typeface;
import com.nexa.chat.feature.auth.AccountAction;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.*;
import android.widget.*;
import androidx.activity.ComponentDialog;
import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AlertDialog;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputLayout;
import com.nexa.chat.R;
import com.nexa.chat.feature.home.SessionManagement.Session;
import java.io.IOException;
import java.text.DateFormat;
import java.util.Date;
import java.util.List;
import java.util.concurrent.Executors;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxWire.Capabilities;
import com.nexa.chat.feature.auth.session.PasswordChange.Result;
import java.util.function.Supplier;
import java.lang.ref.WeakReference;

/** One transient, scoped surface. Never retains passwords or session lists across owners. */
final class AccountSecurity implements AutoCloseable {
    private final HomeFragment host;
    private final ComponentDialog window;
    private final TextView title;
    private final FrameLayout body;
    private final SessionManagement sessions;
    private final Supplier<com.nexa.chat.feature.auth.session.PasswordChange> password;
    private Capabilities admitted;
    private final Runnable profile, privacy;
    private final java.util.concurrent.ExecutorService io = Executors.newSingleThreadExecutor();
    private final TextInputLayout[] fields = new TextInputLayout[3];
    private AlertDialog confirmation;
    private AccountAction accountAction;
    private AccountMenu page;
    private int screen;
    private int generation;
    private boolean closed, saving;

    AccountSecurity(HomeFragment host, SessionManagement sessions,
                    Supplier<com.nexa.chat.feature.auth.session.PasswordChange> password,
                    Runnable profile, Runnable privacy) {
        this.host = host;
        this.sessions = sessions;
        this.password = password;
        this.profile = profile;
        this.privacy = privacy;
        var context = host.requireContext();
        window = new ComponentDialog(context, R.style.Theme_NEXAChat);
        window.requestWindowFeature(Window.FEATURE_NO_TITLE);
        window.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        window.setCanceledOnTouchOutside(false);
        window.setOnDismissListener(d -> close());
        window.getOnBackPressedDispatcher().addCallback(new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() { back(); }
        });
        var root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(context.getColor(R.color.home_background));
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            var bars = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.ime() | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });
        int unit = context.getResources().getDimensionPixelSize(R.dimen.nx_16);
        title = new TextView(context);
        title.setTextSize(21);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(context.getColor(R.color.home_text));
        title.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.nx_chat_back, 0, 0, 0);
        title.setCompoundDrawablePadding(unit);
        title.setPadding(unit, unit, unit, unit);
        title.setOnClickListener(v -> back());
        root.addView(title, -1, -2);
        body = new FrameLayout(context);
        root.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));
        window.setContentView(root);
        window.show();
        window.getWindow().setLayout(-1, -1);
        overview();
    }

    private boolean live() {
        return !closed && host.isAdded() && host.getView() != null
                && (sessions == null || sessions.live());
    }

    private void back() {
        if (saving) return;
        if (!live() || screen == R.string.v4_security) close();
        else if (screen == R.string.p1_session_details) load();
        else overview();
    }

    @Override public void close() {
        if (closed) return;
        closed = true;
        if (confirmation != null) confirmation.dismiss();
        if (accountAction != null) accountAction.close();
        clearFields();
        if (sessions != null) sessions.close();
        io.shutdown();
        body.removeAllViews();
        window.dismiss();
    }

    private void start(int label) {
        generation++;
        admitted = null;
        clearFields();
        screen = label;
        title.setText(label);
        window.setTitle(title.getText());
        body.removeAllViews();
        page = new AccountMenu(host, body);
    }

    private void overview() {
        start(R.string.v4_security);
        page.section(0);
        page.row(R.drawable.nx_nav_privacy, R.string.p1_sessions, host.getString(R.string.p1_sessions_hint),
                this::load).setId(R.id.security_sessions);
        page.row(R.drawable.nx_lock, R.string.p1_password, null, this::changePassword)
                .setId(R.id.security_password);
        page.row(R.drawable.nx_lock, R.string.auth_change_number, null,
                () -> accountAction(AccountAction.Operation.PHONE)).setId(R.id.security_phone);
        page.row(R.drawable.nx_nav_privacy, R.string.account_delete, null,
                () -> accountAction(AccountAction.Operation.DELETE)).setId(R.id.security_delete);
        if (profile != null) {
            page.section(R.string.nav_settings);
            page.row(R.drawable.ic_home_profile, R.string.home_profile, null, () -> leave(profile));
            page.row(R.drawable.nx_nav_privacy, R.string.nav_privacy, null, () -> leave(privacy));
        }
    }

    private void accountAction(AccountAction.Operation operation) {
        if (!live() || !host.isResumed()) return;
        if (accountAction != null) accountAction.close();
        // No scoped TV2 owner or TV3 verification contract is published for these operations.
        accountAction = AccountAction.show(host, operation, this::live, null);
    }

    private void leave(Runnable action) {
        if (!live()) return;
        close();
        action.run();
    }

    private void note(int label, boolean error) {
        var text = page.text(host.getString(label), 15, error ? R.color.nx_error : R.color.home_secondary);
        text.setPadding(page.dp(6), page.dp(12), page.dp(6), page.dp(12));
        text.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        page.content.addView(text);
    }

    private MaterialButton action(int label, Runnable action) {
        var button = new MaterialButton(host.requireContext());
        button.setText(label);
        button.setAllCaps(false);
        button.setMinHeight(page.dp(48));
        button.setOnClickListener(v -> { if (live() && !saving && host.isResumed()) action.run(); });
        page.content.addView(button, -1, -2);
        return button;
    }

    private void progress() {
        var bar = new ProgressBar(host.requireContext());
        bar.setContentDescription(host.getString(R.string.auth_loading));
        page.content.addView(bar);
    }

    private void load() { run(null); }

    private void run(Session target) {
        if (!live()) { close(); return; }
        start(R.string.p1_sessions);
        if (sessions == null) { note(R.string.p1_unavailable, false); return; }
        progress();
        saving = target != null;
        int ticket = generation;
        io.execute(() -> {
            try {
                if (target != null) {
                    sessions.revoke(target);
                    if (!target.here) deliver(ticket, () -> {
                        Toast.makeText(host.requireContext(), R.string.p1_ended, Toast.LENGTH_SHORT).show();
                        load();
                    });
                } else {
                    List<Session> rows = sessions.load();
                    deliver(ticket, () -> showSessions(rows));
                }
            } catch (IOException | RuntimeException failure) {
                boolean disabled = failure instanceof SessionManagement.Disabled;
                deliver(ticket, () -> {
                    start(R.string.p1_sessions);
                    note(disabled ? R.string.p1_unavailable : target == null
                            ? R.string.p1_session_error : R.string.p1_end_error, !disabled);
                    action(R.string.auth_retry, this::load);
                });
            }
        });
    }

    private void deliver(int ticket, Runnable result) {
        body.post(() -> {
            if (closed || ticket != generation) return;
            if (!live()) { close(); return; }
            saving = false;
            result.run();
        });
    }

    private String started(Session session) {
        var fmt = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.MEDIUM,
                host.getResources().getConfiguration().getLocales().get(0));
        return host.getString(R.string.p1_started, fmt.format(Date.from(session.started)));
    }

    private void showSessions(List<Session> rows) {
        start(R.string.p1_sessions);
        if (rows.isEmpty()) note(R.string.p1_empty, false);
        else {
            page.section(0);
            for (Session row : rows) {
                page.row(R.drawable.nx_nav_privacy, row.here ? R.string.p1_this_device : R.string.p1_another_session,
                        started(row), () -> details(row));
            }
        }
        action(R.string.privacy_retry, this::load);
    }

    private void details(Session row) {
        if (!live()) { close(); return; }
        start(R.string.p1_session_details);
        note(row.here ? R.string.p1_this_device : R.string.p1_another_session, false);
        page.content.addView(page.text(started(row), 17, R.color.home_text));
        note(R.string.p1_session_id, false);
        page.content.addView(page.text(row.id.toString(), 15, R.color.home_text));
        note(row.here ? R.string.p1_end_here : R.string.p1_end_other, false);
        action(R.string.p1_end, () -> confirm(R.string.p1_end,
                row.here ? R.string.p1_end_here : R.string.p1_end_other, () -> run(row)))
                .setId(R.id.security_revoke);
    }

    private void confirm(int label, int message, Runnable submit) {
        int ticket = generation;
        confirmation = new MaterialAlertDialogBuilder(host.requireContext())
                .setTitle(label).setMessage(message).setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(label, (d, which) -> {
                    if (ticket == generation && live() && host.isResumed() && !saving) submit.run();
                }).create();
        confirmation.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        confirmation.show();
    }

    private void changePassword() {
        start(R.string.p1_password);
        admitted = null;
        if (password == null || sessions == null) {
            passwordForm(null, 0);
            return;
        }
        progress();
        int ticket = generation;
        io.execute(() -> {
            try {
                Capabilities caps = sessions.capabilities();
                deliver(ticket, () -> passwordForm(caps, 0));
            } catch (SessionManagement.Disabled disabled) {
                deliver(ticket, () -> passwordForm(null, 0));
            } catch (IOException | RuntimeException unavailable) {
                deliver(ticket, () -> {
                    start(R.string.p1_password);
                    note(R.string.p1_exchange_unavailable, true);
                    action(R.string.auth_retry, this::changePassword);
                });
            }
        });
    }

    private void passwordForm(Capabilities caps, int error) {
        start(R.string.p1_password);
        admitted = caps != null && caps.passwordChange ? caps : null;
        if (admitted == null) note(R.string.p1_password_off, false);
        if (error != 0) note(error, true);
        int[] hints = {R.string.p1_current, R.string.p1_new, R.string.p1_confirm};
        int[] ids = {R.id.security_current, R.id.security_new, R.id.security_confirm};
        for (int i = 0; i < fields.length; i++) {
            var field = (TextInputLayout) host.getLayoutInflater().inflate(
                    R.layout.security_password_field, page.content, false);
            fields[i] = field;
            field.setHint(hints[i]);
            field.setSaveFromParentEnabled(false);
            field.getEditText().setId(ids[i]);
            if (i == 2) field.getEditText().setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE
                    | android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
            page.content.addView(field);
        }
        note(R.string.p1_warning, false);
        var submit = action(R.string.p1_password, () -> {
            if (admitted != null && valid(true)) confirm(R.string.p1_password, R.string.p1_warning, this::submit);
        });
        submit.setId(R.id.security_submit);
        submit.setEnabled(admitted != null);
        TextWatcher watcher = new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) { if (!clearing) valid(false); }
        };
        for (var field : fields) field.getEditText().addTextChangedListener(watcher);
    }

    private boolean clearing;
    private Editable value(int index) { return fields[index].getEditText().getText(); }

    private void clearFields() {
        clearing = true;
        for (int i = 0; i < fields.length; i++) {
            if (fields[i] != null) value(i).clear();
            fields[i] = null;
        }
        clearing = false;
    }

    private boolean valid(boolean submitting) {
        var errors = PasswordChange.errors(value(0), value(1), value(2));
        boolean ok = true;
        for (int i = 0; i < fields.length; i++) {
            var error = errors[i];
            if (error == null || !submitting && value(i).length() == 0) {
                fields[i].setError(null);
                continue;
            }
            ok = false;
            int label = error == PasswordChange.Problem.LENGTH ? R.string.p1_length
                    : error == PasswordChange.Problem.SAME ? R.string.p1_different
                    : error == PasswordChange.Problem.MISMATCH ? R.string.p1_mismatch : R.string.p1_required;
            fields[i].setError(host.getString(label));
        }
        return ok;
    }

    private char[] copy(int index) {
        Editable input = value(index);
        char[] result = new char[input.length()];
        input.getChars(0, result.length, result, 0);
        return result;
    }

    private void submit() {
        if (password == null || admitted == null || !live() || !valid(true)) return;
        var exchange = password.get();
        var caps = admitted;
        if (exchange == null) { passwordForm(null, 0); return; }
        char[] old = copy(0), next = copy(1);
        start(R.string.p1_password);
        saving = true;
        progress();
        int ticket = generation;
        var screen = new WeakReference<>(this);
        var app = host.requireContext().getApplicationContext();
        // The retained owner consumes both arrays, even on a synchronous rejection.
        boolean accepted = exchange.submit(caps, old, next, result -> {
            if (result == Result.CHANGED || result == Result.SIGN_IN_REQUIRED || result == Result.UNKNOWN) {
                int label = result == Result.CHANGED ? R.string.p1_changed
                        : result == Result.UNKNOWN ? R.string.p1_change_unknown : R.string.auth_session_rejected;
                // The scoped exchange already retired the owner before this callback.
                Toast.makeText(app, label, Toast.LENGTH_LONG).show();
                return;
            }
            AccountSecurity view = screen.get();
            if (view != null) view.finishPassword(ticket, caps, result);
        });
        if (!accepted && ticket == generation && saving) finishPassword(ticket, caps, Result.UNAVAILABLE);
    }

    private void finishPassword(int ticket, Capabilities caps, Result result) {
        if (!live() || ticket != generation || !saving) return;
        saving = false;
        if (result == Result.UNAVAILABLE) {
            // Retry only rechecks capabilities. A fresh form and confirmation are required.
            start(R.string.p1_password);
            note(R.string.p1_exchange_unavailable, true);
            action(R.string.auth_retry, this::changePassword);
            return;
        }
        int error = result == Result.RATE_LIMITED ? R.string.p1_rate_limit
                : result == Result.INVALID ? R.string.p1_invalid_password : R.string.p1_change_error;
        passwordForm(caps, error);
    }
}
