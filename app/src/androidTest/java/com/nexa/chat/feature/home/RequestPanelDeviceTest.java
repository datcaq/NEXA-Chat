package com.nexa.chat.feature.home;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.Espresso.pressBack;
import static androidx.test.espresso.action.ViewActions.*;
import static androidx.test.espresso.assertion.ViewAssertions.*;
import static androidx.test.espresso.matcher.ViewMatchers.*;
import static org.hamcrest.Matchers.not;
import static org.junit.Assert.*;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import com.nexa.chat.MainActivity;
import com.nexa.chat.R;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.Scope;
import com.nexa.chat.feature.messaging.v4.MessagingContract;
import com.nexa.chat.feature.messaging.v4.MessagingRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class RequestPanelDeviceTest {
    private final Scope scope = new Scope(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
    private final AtomicReference<Scope> live = new AtomicReference<>(scope);
    private final AtomicReference<MessagingContract.Command> submitted = new AtomicReference<>();
    private final MessagingRepository repository = new MessagingRepository(scope, live::get,
            command -> submitted.compareAndSet(null, command));
    private final MessagingContract.Request row = new MessagingContract.Request(UUID.randomUUID(),
            UUID.randomUUID(), scope.account(), 10, MessagingContract.Status.PENDING, true);
    private HomeFragment host;

    private ActivityScenario<MainActivity> menu() {
        var scenario = ActivityScenario.launch(MainActivity.class);
        scenario.onActivity(activity -> {
            host = new HomeFragment();
            host.bindQuickActions(() -> live.get() == scope);
            host.bindMenu(() -> fail("Requests cannot sign out"), null);
            activity.getSupportFragmentManager().beginTransaction().replace(R.id.main_content, host).commitNow();
        });
        onView(withId(R.id.home_tab_menu)).perform(click());
        return scenario;
    }

    private void open() {
        onView(withId(R.id.menu_requests)).perform(scrollTo(), click());
    }

    private void prepare() {
        assertTrue(repository.replace(repository.generation(), scope, 10,
                Collections.singletonList(row), Collections.emptyMap()));
        host.requests.present(repository, request -> new RequestPanel.Preview(request,
                "Test sender", "Test introduction", Instant.now(), null), null, false);
    }

    @Test public void noContractShowsNoInventedInboxAndDoesNotSaveOrSendDraft() {
        try (var scenario = menu()) {
            onView(withId(R.id.requests_badge)).check(matches(not(isDisplayed())));
            open();
            onView(withText(R.string.requests_off)).check(matches(isDisplayed()));
            onView(withText(R.string.v4_no_requests)).check(doesNotExist());
            onView(withId(R.id.requests_compose)).perform(scrollTo(), click());
            onView(withId(R.id.requests_text)).perform(scrollTo(), replaceText("Private draft"));
            onView(withId(R.id.requests_text)).check((view, error) -> {
                if (error != null) throw error;
                assertFalse(view.isSaveEnabled());
            });
            onView(withId(R.id.requests_send)).check(matches(not(isEnabled())));
            pressBack();
            onView(withId(R.id.requests_compose)).perform(scrollTo(), click());
            onView(withId(R.id.requests_text)).check(matches(withText("")));
            assertNull(submitted.get());
        }
    }

    @Test public void separateBadgeAndPendingDecisionUseOnlyConfirmedRequest() {
        try (var scenario = menu()) {
            scenario.onActivity(activity -> prepare());
            onView(withId(R.id.requests_badge)).check(matches(withText("1")));
            open();
            onView(withText("Test sender")).perform(scrollTo(), click());
            onView(withText("Test introduction")).check(matches(isDisplayed()));
            onView(withId(R.id.requests_block)).check(matches(not(isEnabled())));
            onView(withId(R.id.requests_accept)).perform(scrollTo(), click());
            assertNotNull(submitted.get());
            assertEquals(MessagingContract.Action.ACCEPT, submitted.get().action);
            assertEquals(row.id, submitted.get().target);
            assertEquals(Long.valueOf(row.revision), submitted.get().expectedRevision);
            scenario.onActivity(activity -> assertEquals(Integer.valueOf(1), repository.unreadRequests()));
        }
    }

    @Test public void retiredOwnerCannotActOnAnOpenDetail() {
        try (var scenario = menu()) {
            scenario.onActivity(activity -> prepare());
            open();
            onView(withText("Test sender")).perform(scrollTo(), click());
            scenario.onActivity(activity -> live.set(null));
            onView(withId(R.id.requests_decline)).perform(scrollTo(), click());
            assertNull(submitted.get());
            scenario.onActivity(activity -> host.closeSecurity());
            onView(withText("Test introduction")).check(doesNotExist());
            onView(withId(R.id.requests_badge)).check(matches(not(isDisplayed())));
        }
    }

    @Test public void sentRequestsCannotBeAcceptedOrCountedInTheBadge() {
        try (var scenario = menu()) {
            scenario.onActivity(activity -> {
                var outgoing = new MessagingContract.Request(UUID.randomUUID(), scope.account(),
                        row.sender, 1, MessagingContract.Status.PENDING, true);
                assertTrue(repository.replace(repository.generation(), scope, 1,
                        Collections.singletonList(outgoing), Collections.emptyMap()));
                host.requests.present(repository, request -> new RequestPanel.Preview(request,
                        "Recipient", "Introduction", Instant.now(), null), null, false);
            });
            onView(withId(R.id.requests_badge)).check(matches(not(isDisplayed())));
            open();
            onView(withText("Recipient")).check(doesNotExist());
            onView(withId(R.id.requests_outgoing)).perform(scrollTo(), click());
            onView(withText("Recipient")).perform(scrollTo(), click());
            onView(withId(R.id.requests_accept)).check(doesNotExist());
            onView(withId(R.id.requests_decline)).check(doesNotExist());
            onView(withText(R.string.requests_pending)).check(matches(isDisplayed()));
            assertNull(submitted.get());
        }
    }

    @Test public void reversePairRedirectsToExistingIncomingRequestWithoutSubmitting() {
        try (var scenario = menu()) {
            scenario.onActivity(activity -> {
                prepare();
                host.requests.introductionState(row.sender, true, null);
            });
            open();
            onView(withId(R.id.requests_compose)).perform(scrollTo(), click());
            onView(withId(R.id.requests_text)).check(doesNotExist());
            onView(withText(R.string.requests_reverse)).check(matches(isDisplayed()));
            onView(withId(R.id.requests_existing)).perform(scrollTo(), click());
            onView(withText("Test introduction")).check(matches(isDisplayed()));
            onView(withId(R.id.requests_accept)).check(matches(isEnabled()));
            assertNull(submitted.get());
        }
    }

    @Test public void expiredIncomingCannotBeDecidedOrCountedAndBlockMustStillBeAuthorized() {
        try (var scenario = menu()) {
            var block = new AtomicReference<Runnable>(() -> fail("retired permission"));
            scenario.onActivity(activity -> {
                assertTrue(repository.replace(repository.generation(), scope, 1,
                        Collections.singletonList(row), Collections.emptyMap()));
                host.requests.present(repository, request -> new RequestPanel.Preview(request,
                        "Sender", "Intro", Instant.now().minus(Duration.ofDays(31)), block.get()), null, false);
            });
            onView(withId(R.id.requests_badge)).check(matches(not(isDisplayed())));
            open();
            onView(withText("Sender")).perform(scrollTo(), click());
            onView(withText(R.string.requests_expired)).check(matches(isDisplayed()));
            onView(withId(R.id.requests_accept)).check(doesNotExist());
            onView(withId(R.id.requests_decline)).check(doesNotExist());
            onView(withId(R.id.requests_block)).perform(scrollTo(), click());
            block.set(null);
            onView(withId(R.id.requests_block)).perform(scrollTo(), click());
            assertNull(submitted.get());
        }
    }

    @Test public void decisionTimeAndPermissionMustBothAllowANewDraft() {
        try (var scenario = menu()) {
            var outgoing = new MessagingContract.Request(UUID.randomUUID(), scope.account(),
                    row.sender, 3, MessagingContract.Status.REJECTED, false);
            var decision = new AtomicReference<>(Instant.now().minus(Duration.ofDays(2)));
            scenario.onActivity(activity -> {
                assertTrue(repository.replace(repository.generation(), scope, 3,
                        Collections.singletonList(outgoing), Collections.emptyMap()));
                host.requests.present(repository, request -> new RequestPanel.Preview(request,
                        "Recipient", "Previous introduction", Instant.now().minus(Duration.ofDays(10)),
                        null, decision.get(), true), null, false);
            });
            open();
            onView(withId(R.id.requests_outgoing)).perform(scrollTo(), click());
            onView(withText("Recipient")).perform(scrollTo(), click());
            onView(withId(R.id.requests_resend)).check(matches(not(isEnabled())));
            pressBack();
            decision.set(Instant.now().minus(Duration.ofDays(8)));
            onView(withText("Recipient")).perform(scrollTo(), click());
            onView(withId(R.id.requests_resend)).perform(scrollTo(), click());
            onView(withId(R.id.requests_text)).check(matches(withText("")));
            onView(withId(R.id.requests_send)).check(matches(not(isEnabled())));
            assertNull(submitted.get());
        }
    }
}
