package com.nexa.chat.feature.home;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.Espresso.pressBack;
import static androidx.test.espresso.action.ViewActions.*;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.*;
import static org.hamcrest.Matchers.not;
import static org.junit.Assert.*;

import android.text.method.PasswordTransformationMethod;
import android.widget.EditText;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import com.google.android.material.textfield.TextInputLayout;
import com.nexa.chat.MainActivity;
import com.nexa.chat.R;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public final class AccountSecurityDeviceTest {
    private ActivityScenario<MainActivity> open() {
        var scenario = ActivityScenario.launch(MainActivity.class);
        scenario.onActivity(activity -> {
            var home = new HomeFragment();
            home.bindMenu(() -> fail("Unavailable actions may not sign out"), null);
            activity.getSupportFragmentManager().beginTransaction().replace(R.id.main_content, home).commitNow();
        });
        onView(withId(R.id.home_tab_menu)).perform(click());
        onView(withId(R.id.menu_security)).perform(scrollTo(), click());
        return scenario;
    }

    @Test public void unsupportedAccountChangesDoNotCollectCredentialsOrOfferSubmission() {
        try (var scenario = open()) {
            for (int id : new int[]{R.id.security_phone, R.id.security_delete}) {
                onView(withId(id)).perform(scrollTo(), click());
                onView(withId(R.id.account_action_off)).check(matches(isDisplayed()));
                onView(isAssignableFrom(EditText.class)).check(androidx.test.espresso.assertion.ViewAssertions.doesNotExist());
                onView(withText(android.R.string.cancel)).perform(click());
            }
            onView(withId(R.id.security_password)).check(matches(isDisplayed()));
        }
    }

    @Test public void disabledSessionsShowNoDeviceInventoryAndBackReturnsToMenu() {
        try (var scenario = open()) {
            onView(withId(R.id.security_sessions)).perform(click());
            onView(withText(R.string.p1_unavailable)).check(matches(isDisplayed()));
            onView(withText(R.string.p1_this_device)).check(androidx.test.espresso.assertion.ViewAssertions.doesNotExist());
            pressBack();
            onView(withId(R.id.security_password)).check(matches(isDisplayed()));
            pressBack();
            onView(withId(R.id.menu_security)).check(matches(isDisplayed()));
        }
    }

    @Test public void privatePasswordFormValidatesLocallyAndCannotSubmitOnThisRuntime() {
        try (var scenario = open()) {
            onView(withId(R.id.security_password)).perform(click());
            onView(withText(R.string.p1_password_off)).check(matches(isDisplayed()));
            onView(withId(R.id.security_current)).perform(replaceText("first"));
            onView(withId(R.id.security_new)).perform(replaceText("first"));
            onView(withText(R.string.p1_different)).check(matches(isDisplayed()));
            onView(withId(R.id.security_new)).perform(replaceText("second"));
            onView(withId(R.id.security_confirm)).perform(replaceText("typo"));
            onView(withText(R.string.p1_mismatch)).check(matches(isDisplayed()));
            onView(withId(R.id.security_confirm)).perform(replaceText("second"));
            onView(withId(R.id.security_submit)).check(matches(not(isEnabled())));
            onView(withId(R.id.security_new)).check((v, error) -> {
                if (error != null) throw error;
                var edit = (EditText) v;
                assertFalse(edit.isSaveEnabled());
                assertTrue(edit.getTransformationMethod() instanceof PasswordTransformationMethod);
                android.view.ViewParent parent = edit.getParent();
                while (!(parent instanceof TextInputLayout)) parent = parent.getParent();
                var field = (TextInputLayout) parent;
                assertEquals(TextInputLayout.END_ICON_PASSWORD_TOGGLE, field.getEndIconMode());
                field.findViewById(com.google.android.material.R.id.text_input_end_icon).performClick();
                assertFalse(edit.getTransformationMethod() instanceof PasswordTransformationMethod);
                field.findViewById(com.google.android.material.R.id.text_input_end_icon).performClick();
                assertTrue(edit.getTransformationMethod() instanceof PasswordTransformationMethod);
            });
            pressBack();
            onView(withId(R.id.security_password)).perform(click());
            for (int id : new int[]{R.id.security_current, R.id.security_new, R.id.security_confirm})
                onView(withId(id)).check(matches(withText("")));
        }
    }
}
