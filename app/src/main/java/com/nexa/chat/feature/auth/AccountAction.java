package com.nexa.chat.feature.auth;

import android.os.SystemClock;
import android.text.InputType;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.*;
import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.*;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.nexa.chat.R;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** Transient presentation only. The scoped owner chooses the next screen after server verification. */
public final class AccountAction implements AutoCloseable, DefaultLifecycleObserver {
    public enum Operation { RECOVER, PHONE, DELETE }
    public enum Step { IDENTIFIER, REAUTHENTICATE, VERIFY, RESET, CONFIRM, DONE }
    public enum Error { NONE, INVALID, RATE_LIMIT, CONFLICT, UNAVAILABLE, UNCONFIRMED }

    /** retryAt is an elapsedRealtime deadline provided by the owner, never a local OTP policy. */
    public static final class Page {
        public final Step step;
        public final Error error;
        public final long retryAt;
        public final boolean resend;
        public Page(Step step, Error error, long retryAt, boolean resend) {
            this.step = java.util.Objects.requireNonNull(step);
            this.error = java.util.Objects.requireNonNull(error);
            this.retryAt = retryAt;
            this.resend = resend && step == Step.VERIFY;
        }
        public long seconds(long now) {
            long wait = retryAt <= now ? 0 : retryAt - now;
            return wait / 1000 + (wait % 1000 == 0 ? 0 : 1);
        }
    }

    /** No endpoint, proof, credential store or challenge generator belongs to this view.
     * The operation-specific owner consumes a transient array synchronously, posts results
     * to the main thread, and handles session retirement independently of view lifetime. */
    public interface Owner {
        Page initial();
        void submit(String e164, char[] privateInput, Consumer<Page> result);
        void resend(Consumer<Page> result);
        void detach();
    }

    private final Fragment host;
    private final Lifecycle lifecycle;
    private final BooleanSupplier current;
    private final Operation operation;
    private final Owner owner;
    private final AlertDialog dialog;
    private final LinearLayout body;
    private final ArrayList<EditText> fields = new ArrayList<>();
    private int generation;
    private boolean closed, pending;
    private Runnable timer;
    private Page page;
    private MaterialButton submit, resend;
    private TextView status;
    private CheckBox consent;

    public static AccountAction show(Fragment host, Operation operation, BooleanSupplier current, Owner owner) {
        return new AccountAction(host, operation, current, owner);
    }

    private AccountAction(Fragment host, Operation op, BooleanSupplier current, Owner owner) {
        this.host = host;
        this.operation = op;
        this.current = current;
        this.owner = owner;
        lifecycle = host.getViewLifecycleOwner().getLifecycle();
        var ctx = host.requireContext();
        var scroll = new ScrollView(ctx);
        body = new LinearLayout(ctx);
        body.setOrientation(LinearLayout.VERTICAL);
        int gap = ctx.getResources().getDimensionPixelSize(R.dimen.nx_16);
        body.setPadding(gap, gap / 2, gap, gap);
        scroll.addView(body);
        int title = op == Operation.RECOVER ? R.string.v4_forgot
                : op == Operation.PHONE ? R.string.auth_change_number : R.string.account_delete;
        dialog = new MaterialAlertDialogBuilder(ctx).setTitle(title).setView(scroll)
                .setNegativeButton(android.R.string.cancel, null).create();
        dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        dialog.setOnDismissListener(d -> close());
        lifecycle.addObserver(this);
        if (!live()) { close(); return; }
        dialog.show();
        Page initial = null;
        if (owner != null) {
            try { initial = owner.initial(); }
            catch (IllegalStateException | java.util.concurrent.RejectedExecutionException unavailable) {
                label(R.string.auth_challenge_unavailable);
                return;
            }
        }
        display(initial);
    }

    private boolean live() {
        return !closed && host.isAdded() && lifecycle.getCurrentState().isAtLeast(Lifecycle.State.RESUMED)
                && current.getAsBoolean();
    }

    private TextView label(int text) {
        var view = new TextView(body.getContext());
        view.setText(text);
        view.setTextSize(16);
        view.setTextColor(body.getContext().getColor(R.color.home_text));
        view.setPadding(0, 8, 0, 8);
        body.addView(view, -1, -2);
        return view;
    }

    private EditText field(int hint, int type) {
        EditText input = new androidx.appcompat.widget.AppCompatEditText(body.getContext());
        input.setInputType(type);
        input.setHint(hint);
        input.setSingleLine(true);
        input.setSaveEnabled(false);
        input.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        int ticket = generation;
        boolean firstPassword = page.step == Step.RESET && fields.isEmpty();
        input.setImeOptions(EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING |
                (firstPassword ? EditorInfo.IME_ACTION_NEXT : EditorInfo.IME_ACTION_DONE));
        input.setOnEditorActionListener((v, action, event) -> {
            if (ticket != generation || closed) return true;
            if (firstPassword && action == EditorInfo.IME_ACTION_NEXT && fields.size() == 2) {
                fields.get(1).requestFocus();
                return true;
            }
            if (action != EditorInfo.IME_ACTION_DONE) return false;
            send(false);
            return true;
        });
        fields.add(input);
        body.addView(input, -1, -2);
        return input;
    }

    private MaterialButton button(int title, boolean again) {
        MaterialButton result = new MaterialButton(body.getContext());
        result.setText(title);
        result.setAllCaps(false);
        int ticket = generation;
        result.setOnClickListener(v -> {
            if (ticket == generation && v == (again ? resend : submit)) send(again);
        });
        body.addView(result, -1, -2);
        return result;
    }

    private void clear() {
        generation++;
        if (timer != null) body.removeCallbacks(timer);
        timer = null;
        for (var field : fields) field.getText().clear();
        fields.clear();
        consent = null;
        submit = resend = null;
        body.removeAllViews();
    }

    private void display(Page next) {
        if (!live()) { close(); return; }
        clear();
        pending = false;
        page = next;
        if (operation == Operation.DELETE) label(R.string.account_delete_warning);
        if (operation == Operation.PHONE) label(R.string.account_phone_hint);
        if (owner == null || next == null || !allowed(operation, next.step)) {
            label(operation == Operation.RECOVER ? R.string.v4_recovery : R.string.account_action_off)
                    .setId(R.id.account_action_off);
            return;
        }
        if (next.error == Error.UNCONFIRMED || (next.error == Error.RATE_LIMIT && next.retryAt <= 0)) {
            label(next.error == Error.UNCONFIRMED ? R.string.account_unconfirmed
                    : R.string.auth_challenge_rate_limited);
            return;
        }
        int password = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD |
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS;
        switch (next.step) {
            case IDENTIFIER:
                label(R.string.account_international);
                field(R.string.auth_phone, InputType.TYPE_CLASS_PHONE);
                break;
            case REAUTHENTICATE: field(R.string.p1_current, password); break;
            case VERIFY: field(R.string.auth_verification_code, password); break;
            case RESET:
                field(R.string.p1_new, password);
                field(R.string.p1_confirm, password);
                break;
            case CONFIRM:
                consent = new CheckBox(body.getContext());
                consent.setText(operation == Operation.DELETE ? R.string.account_delete : R.string.auth_change_number);
                body.addView(consent);
                consent.setOnCheckedChangeListener((v,c) -> refresh());
                break;
            case DONE:
                if (next.error == Error.NONE) label(R.string.account_confirmed);
                else label(R.string.account_unconfirmed);
                return;
        }
        status = label(R.string.auth_loading);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        submit = button(next.step == Step.CONFIRM && operation == Operation.DELETE
                ? R.string.account_delete : R.string.auth_continue, false);
        if (next.resend) resend = button(R.string.account_resend, true);
        timer = this::refresh;
        refresh();
    }

    static boolean allowed(Operation op, Step step) {
        if (step == Step.RESET) return op == Operation.RECOVER;
        if (step == Step.IDENTIFIER) return op != Operation.DELETE;
        if (step == Step.REAUTHENTICATE || step == Step.CONFIRM) return op != Operation.RECOVER;
        return true;
    }

    private void refresh() {
        if (!live()) { close(); return; }
        if (pending || submit == null) return;
        body.removeCallbacks(timer);
        long delay = page.seconds(SystemClock.elapsedRealtime());
        boolean limited = page.error == Error.RATE_LIMIT && delay > 0;
        submit.setEnabled(!limited && (consent == null || consent.isChecked()));
        for (var input : fields) input.setEnabled(!limited);
        if (consent != null) consent.setEnabled(!limited);
        if (resend != null) {
            resend.setEnabled(delay == 0);
            resend.setText(delay > 0 && !limited ? host.getString(R.string.account_wait, delay)
                    : host.getString(R.string.account_resend));
        }
        if (delay > 0 && (limited || resend != null)) body.postDelayed(timer, 1000);
        if (limited) {
            status.setText(host.getString(R.string.account_wait, delay));
        } else {
            switch (page.error) {
                case INVALID: status.setText(R.string.auth_challenge_rejected); break;
                case CONFLICT: status.setText(R.string.account_conflict); break;
                case UNAVAILABLE: status.setText(R.string.auth_challenge_unavailable); break;
                default: status.setText("");
            }
        }
        status.setVisibility(status.length() == 0 ? View.GONE : View.VISIBLE);
    }

    private void send(boolean again) {
        if (!live()) { close(); return; }
        if (pending || owner == null) return;
        refresh();
        var action = again ? resend : submit;
        if (action == null || !action.isEnabled()) return;
        String phone = null;
        char[] secret = new char[0];
        if (!again && !fields.isEmpty()) {
            var input = fields.get(0);
            var value = input.getText();
            if (page.step == Step.IDENTIFIER) {
                phone = value.toString().trim().startsWith("+") ? PhoneNumberValidator.toE164(value.toString(), "ZZ") : null;
                if (phone == null) { input.setError(host.getString(R.string.auth_error_phone_invalid)); return; }
            } else {
                if (value.length() == 0) {
                    input.setError(host.getString(page.step == Step.VERIFY
                            ? R.string.account_code_required : R.string.auth_error_password_required));
                    input.requestFocus();
                    return;
                }
                if (page.step == Step.RESET && !android.text.TextUtils.equals(value, fields.get(1).getText())) {
                    fields.get(1).setError(host.getString(R.string.p1_mismatch)); return;
                }
                secret = new char[value.length()];
                value.getChars(0, value.length(), secret, 0);
            }
        }
        pending = true;
        clear();
        int ticket = generation;
        var progress = new ProgressBar(body.getContext());
        progress.setContentDescription(host.getText(R.string.auth_loading));
        body.addView(progress);
        Consumer<Page> result = next -> {
            if (generation == ticket && pending && !closed) display(next);
        };
        try {
            if (again) owner.resend(result);
            else owner.submit(phone, secret, result);
        } catch (RuntimeException unavailable) {
            result.accept(new Page(page.step, Error.UNCONFIRMED, 0, false));
        } finally { Arrays.fill(secret, '\0'); }
    }

    @Override public void onPause(LifecycleOwner ignored) { close(); }
    @Override public void onDestroy(LifecycleOwner ignored) { close(); }
    @Override public void close() {
        if (closed) return;
        closed = true;
        clear();
        lifecycle.removeObserver(this);
        if (owner != null) owner.detach();
        dialog.dismiss();
    }
}
