package com.nexa.chat.feature.auth;

import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import com.nexa.chat.MainActivity;
import com.nexa.chat.R;
import com.nexa.chat.feature.auth.AccountAction.Error;
import com.nexa.chat.feature.auth.AccountAction.Page;
import com.nexa.chat.feature.auth.AccountAction.Step;
import java.util.function.Consumer;
import org.junit.Test;
import org.junit.runner.RunWith;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.assertion.ViewAssertions.*;
import static androidx.test.espresso.matcher.ViewMatchers.*;
import static org.junit.Assert.*;

/** Only exercises the transient screen. No network, account, challenge or session is created. */
@RunWith(AndroidJUnit4.class)
public class AccountActionDeviceTest {
    private static final class Owner implements AccountAction.Owner {
        Page page = new Page(Step.VERIFY, Error.NONE, 0, false);
        int requests;
        char[] supplied;
        Consumer<Page> result;
        public Page initial() { return page; }
        public void submit(String number, char[] input, Consumer<Page> callback) {
            requests++;
            supplied = input;
            result = callback;
        }
        public void resend(Consumer<Page> callback) { fail("Resend is unavailable"); }
        public void detach() {}
    }

    private static void show(MainActivity activity, Owner owner) {
        var host = activity.getSupportFragmentManager().findFragmentById(R.id.main_content);
        assertNotNull(host);
        AccountAction.show(host, AccountAction.Operation.RECOVER, host::isResumed, owner);
    }

    @Test public void ambiguousResultClearsCodeAndBlocksEvenLateCompletion() {
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            var owner = new Owner();
            scenario.onActivity(activity -> show(activity, owner));
            onView(withHint(R.string.auth_verification_code)).inRoot(isDialog()).check((view, error) -> {
                if (error != null) throw error;
                EditText field = (EditText) view;
                field.onEditorAction(EditorInfo.IME_ACTION_DONE);
                assertEquals(0, owner.requests);
                assertEquals(field.getContext().getString(R.string.account_code_required), field.getError().toString());
                field.setText("fixture");
                field.onEditorAction(EditorInfo.IME_ACTION_DONE);
                assertEquals(1, owner.requests);
                assertEquals(0, field.length());
                assertArrayEquals(new char[7], owner.supplied);
            });
            scenario.onActivity(activity -> {
                owner.result.accept(new Page(Step.VERIFY, Error.UNCONFIRMED, 0, true));
                owner.result.accept(new Page(Step.RESET, Error.NONE, 0, false));
            });
            onView(withText(R.string.account_unconfirmed)).inRoot(isDialog()).check(matches(isDisplayed()));
            onView(isAssignableFrom(EditText.class)).inRoot(isDialog()).check(doesNotExist());
            onView(withText(R.string.account_resend)).inRoot(isDialog()).check(doesNotExist());
            assertEquals(1, owner.requests);
        }
    }

    @Test public void rateLimitWithoutServerDeadlineDoesNotRequestAnyFurtherInput() {
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            var owner = new Owner();
            owner.page = new Page(Step.VERIFY, Error.RATE_LIMIT, 0, true);
            scenario.onActivity(activity -> show(activity, owner));
            onView(withText(R.string.auth_challenge_rate_limited)).inRoot(isDialog()).check(matches(isDisplayed()));
            onView(isAssignableFrom(EditText.class)).inRoot(isDialog()).check(doesNotExist());
            onView(withText(R.string.account_resend)).inRoot(isDialog()).check(doesNotExist());
            assertEquals(0, owner.requests);
        }
    }
}
