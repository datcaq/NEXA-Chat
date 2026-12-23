package com.nexa.chat.feature.messaging;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.Espresso.pressBack;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.longClick;
import static androidx.test.espresso.assertion.ViewAssertions.doesNotExist;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.RootMatchers.isPlatformPopup;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayingAtLeast;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static org.junit.Assert.*;

import android.graphics.Rect;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;
import androidx.test.core.app.ActivityScenario;
import androidx.test.platform.app.InstrumentationRegistry;
import com.nexa.chat.MainActivity;
import com.nexa.chat.R;
import com.nexa.chat.feature.messaging.advanced.ChatAdmission;
import com.nexa.chat.feature.messaging.advanced.MessageActions;
import com.nexa.chat.feature.messaging.advanced.ServingReactionWire;
import com.nexa.chat.feature.messaging.inbox.PremiumInboxState.*;
import com.nexa.chat.ui.MessageColumn;
import com.nexa.chat.ui.MessageDecorations;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Test;

public class MessageDecorationsTest {
    private static final List<String> DISPLAY_ORDER = Arrays.asList("❤️", "😆", "😮", "😢", "😡", "👍");

    private void assertCapsule(String selected) {
        Rect previous = new Rect();
        for (String emoji : DISPLAY_ORDER) {
            onView(withText(emoji)).inRoot(isPlatformPopup()).check((button, missing) -> {
                if (missing != null) throw missing;
                assertTrue(emoji, button.isClickable());
                assertEquals(emoji, emoji.equals(selected), button.isSelected());
                assertTrue(emoji, isDisplayingAtLeast(99).matches(button));
                int min = Math.round(48 * button.getResources().getDisplayMetrics().density);
                assertTrue(emoji, button.getWidth() >= min && button.getHeight() >= min);
                int[] xy = new int[2];
                button.getLocationOnScreen(xy);
                Rect current = new Rect(xy[0], xy[1], xy[0] + button.getWidth(), xy[1] + button.getHeight());
                if (!previous.isEmpty()) {
                    assertEquals("One horizontal row", previous.centerY(), current.centerY(), 1);
                    assertTrue("No overlap or wrapping", previous.right <= current.left);
                }
                previous.set(current);
            });
        }
    }

    private void await(ActivityScenario<MainActivity> scenario, java.util.function.BooleanSupplier ready) {
        var deadline = android.os.SystemClock.uptimeMillis() + 3000;
        var result = new java.util.concurrent.atomic.AtomicBoolean();
        do {
            scenario.onActivity(host -> result.set(ready.getAsBoolean()));
            if (result.get()) return;
            android.os.SystemClock.sleep(25);
        } while (android.os.SystemClock.uptimeMillis() < deadline);
        fail("Popup selection did not reach its current message");
    }

    @Test public void directReactionCapsulePreservesOrderSelectionAndRevisions() {
        var scope = new ChatAdmission(new Scope(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()),
                Type.DIRECT, UUID.randomUUID(), UUID.randomUUID(), 9);
        UUID source = UUID.randomUUID();
        var changes = new ArrayList<String>();
        var operations = new HashSet<UUID>();
        var actions = new MessageActions(scope, () -> scope, pending -> true,
                (owner, operation, message, emoji, revision) -> {
                    assertSame(scope, owner);
                    assertEquals(source, message);
                    assertTrue(operations.add(operation));
                    assertEquals(changes.size(), revision);
                    changes.add(emoji);
                    return true;
                }, ServingReactionWire.EMOJI);
        var column = new AtomicReference<MessageColumn>();
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(host -> {
                var timeline = new MessageColumn(host);
                column.set(timeline);
                timeline.setPadding(0, 220, 0, 0);
                host.addContentView(timeline, new ViewGroup.LayoutParams(-1, -1));
                var binding = new MessageDecorations(timeline, actions, null);
                var text = timeline.message("Menu example", false, null, "Menu example", actions::current);
                binding.bind(text, source, null, null);
                binding.publish();
                // A peer's reaction must not select the current user's button.
                assertTrue(actions.reactions.merge(scope, null, actions.reactions.decode(
                        source, "0", Collections.singletonMap("👍", "1"), null)));
            });
            String mine = null;
            for (String choice : Arrays.asList("❤️", "😆", "😆")) {
                onView(withText("Menu example")).perform(longClick());
                assertCapsule(mine);
                onView(withText(android.R.string.copy)).inRoot(isPlatformPopup()).check(matches(isDisplayed()));
                onView(withText(R.string.tr_translate)).inRoot(isPlatformPopup()).check(matches(isDisplayed()));
                onView(withText(choice)).inRoot(isPlatformPopup()).perform(click());
                await(scenario, () -> column.get().hasWindowFocus());
                String expected = choice.equals(mine) ? null : choice;
                scenario.onActivity(host -> {
                    assertEquals(expected, changes.get(changes.size() - 1));
                    Map<String, String> counts = new LinkedHashMap<>();
                    counts.put("👍", "1");
                    if (expected != null) counts.put(expected, "1");
                    assertTrue(actions.reactions.merge(scope, null, actions.reactions.decode(
                            source, Integer.toString(changes.size()), counts, expected)));
                });
                mine = expected;
            }
            assertEquals(Arrays.asList("❤️", "😆", null), changes);
            onView(withText("Menu example")).perform(longClick());
            assertCapsule(null);
            pressBack();
            await(scenario, () -> column.get().hasWindowFocus());
            onView(withText("Menu example")).check(matches(isDisplayed()));
            assertEquals(3, changes.size());
        }
    }

    @Test public void groupTypedMenuDropsTextActionsAndRetiresWithItsSource() {
        var scope = new ChatAdmission(new Scope(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()),
                Type.GROUP, UUID.randomUUID(), UUID.randomUUID(), 17);
        var source = UUID.randomUUID();
        var actions = new MessageActions(scope, () -> scope, pending -> true,
                (owner, operation, message, emoji, revision) -> {
                    throw new AssertionError("Dismissing the menu must not send a reaction");
                }, ServingReactionWire.EMOJI);
        var column = new AtomicReference<MessageColumn>();
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(host -> {
                var timeline = new MessageColumn(host);
                column.set(timeline);
                timeline.setPadding(0, 220, 0, 0);
                host.addContentView(timeline, new ViewGroup.LayoutParams(-1, -1));
                var binding = new MessageDecorations(timeline, actions, null);
                var anchor = timeline.message("Audio example", true, null, null, null);
                timeline.actionMenu(anchor, actions::current);
                binding.bind(anchor, source, null, null);
                binding.publish();
                assertTrue(actions.reactions.merge(scope, null, actions.reactions.decode(
                        source, "4", Collections.singletonMap("😮", "1"), "😮")));
            });
            onView(withText("Audio example")).perform(longClick());
            assertCapsule("😮");
            onView(withText(android.R.string.copy)).inRoot(isPlatformPopup()).check(doesNotExist());
            onView(withText(R.string.tr_translate)).inRoot(isPlatformPopup()).check(doesNotExist());
            onView(withText(R.string.message_reply)).inRoot(isPlatformPopup()).check(matches(isDisplayed()));
            scenario.onActivity(host -> actions.hide(scope, source));
            await(scenario, () -> column.get().hasWindowFocus());
            onView(withText("Audio example")).check(doesNotExist());
            onView(withText("😮")).check(doesNotExist());
        }
    }

    @Test public void translationIsSeparateAndRevocationClearsIt() {
        var scope = new ChatAdmission(new Scope(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()),
                Type.DIRECT, UUID.randomUUID(), UUID.randomUUID(), 9);
        var actions = new MessageActions(scope, () -> scope, null, null, Collections.emptyList());
        var column = new AtomicReference<MessageColumn>();
        var source = UUID.randomUUID();
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(host -> {
                var timeline = new MessageColumn(host);
                timeline.setPadding(0,220,0,0);
                column.set(timeline);
                host.addContentView(timeline,new ViewGroup.LayoutParams(-1,-1));
                var binding = new MessageDecorations(timeline, actions, null);
                binding.translations(new com.nexa.chat.feature.translation.TranslationSession.Engine() {
                    public void translate(com.nexa.chat.feature.translation.TranslationSession.Direction direction,
                            java.util.function.Supplier<String> original, java.util.function.Consumer<String> done) {
                        assertEquals("hello",original.get());
                        done.accept("xin chào");
                    }
                    public void close() {}
                });
                var first = timeline.message("hello",false,null,"hello",actions::current);
                binding.bind(first,source,null,null);
                binding.publish();
            });
            onView(withText("hello")).check(matches(isDisplayed()));
            scenario.onActivity(host -> assertTrue(column.get().getChildAt(0).performLongClick()));
            onView(withText(R.string.v4_translate_vi))
                    .inRoot(isPlatformPopup()).perform(click());
            await(scenario, () -> column.get().getChildCount() == 2);
            scenario.onActivity(host -> {
                var original = (TextView) column.get().getChildAt(0);
                var label = (TextView) column.get().getChildAt(1);
                assertEquals("hello",original.getText().toString());
                assertEquals(host.getString(R.string.v4_translation,"xin chào"),label.getText().toString());
                actions.hide(scope,source);
                assertEquals("",label.getText().toString());
                assertNull(label.getParent());
                assertEquals("",original.getText().toString());
                actions.close();
            });
        }
    }

    @Test public void typedReplyTracksLocalizedMetadataAndReactionsFollowEveryPart() {
        UUID source = UUID.randomUUID(), reply = UUID.randomUUID();
        var scope = new ChatAdmission(new Scope(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()),
                Type.GROUP, UUID.randomUUID(), UUID.randomUUID(), 17);
        var actions = new MessageActions(scope, () -> scope, operation -> true,
                (admission, key, id, emoji, rev) -> true, Collections.singleton("👍"));
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(host -> {
                var column = new MessageColumn(host);
                var binding = new MessageDecorations(column, actions, null);
                var anchor = column.message(host.getString(R.string.media_working), false, null, null, null);
                column.decorate(anchor, false, true, true, () -> {});
                column.actionMenu(anchor, actions::current);
                binding.bind(anchor, source, null, null);
                View first = new View(host), second = new View(host);
                column.addView(first, column.indexOfChild(anchor) + 1);
                column.addView(second, column.indexOfChild(first) + 1);
                column.typedCard(anchor, first);
                column.typedCard(anchor, second);
                column.typedChanged();
                assertSame(column, first.getParent());
                var answer = column.message("Answer", true, null, "Answer", actions::current);
                binding.bind(answer, reply, source, null);
                binding.publish();
                actions.select(source);
                actions.reactions.merge(scope, null, actions.reactions.decode(source, "1",
                        Collections.singletonMap("👍", "1"), null));
                String label = host.getString(R.string.media_voice_message);
                anchor.setText(label);
                column.typedChanged();
                var quote = (TextView) column.getChildAt(column.indexOfChild(answer) - 1);
                var badge = (TextView) column.getChildAt(column.indexOfChild(second) + 1);
                assertEquals("↪ " + label, quote.getText().toString());
                assertTrue(binding.draft().getText().toString().contains(label));
                assertEquals(android.view.Gravity.END, ((LinearLayout.LayoutParams) quote.getLayoutParams()).gravity);
                assertEquals("👍 1", badge.getText().toString());
                assertEquals(((LinearLayout.LayoutParams) anchor.getLayoutParams()).getMarginStart(),
                        ((LinearLayout.LayoutParams) badge.getLayoutParams()).getMarginStart());
                actions.hide(scope, source);
                assertNull(first.getParent());
                assertNull(second.getParent());
                assertNull(quote.getParent());
                assertNull(badge.getParent());
                assertEquals("", binding.draft().getText().toString());
                binding.close();
            });
        }
    }

    @Test public void replyMenuScrollReactionAndRevocationScrubExistingViews() {
        UUID source = UUID.randomUUID(), reply = UUID.randomUUID();
        var scope = new ChatAdmission(new Scope(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()),
                Type.GROUP, UUID.randomUUID(), UUID.randomUUID(), 17);
        var selected = new AtomicReference<UUID>();
        var actions = new MessageActions(scope, () -> scope, operation -> true, (admission, key, id, emoji, rev) -> {
            selected.set(id);
            return true;
        }, Collections.singleton("👍"));
        var column = new AtomicReference<MessageColumn>();
        var draft = new AtomicReference<TextView>();
        var scroll = new AtomicReference<ScrollView>();
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(host -> {
                var layout = new LinearLayout(host);
                layout.setOrientation(LinearLayout.VERTICAL);
                layout.setPadding(0, 220, 0, 0);
                var viewport = new ScrollView(host);
                scroll.set(viewport);
                var timeline = new MessageColumn(host);
                column.set(timeline);
                viewport.addView(timeline);
                layout.addView(viewport, new LinearLayout.LayoutParams(-1, 500));
                var binding = new MessageDecorations(timeline, actions, null);
                draft.set(binding.draft());
                layout.addView(binding.draft());
                host.addContentView(layout, new ViewGroup.LayoutParams(-1, -1));
                var first = timeline.message("Private original", false, null, "Private original", actions::current);
                binding.bind(first, source, null, null);
                for (int i = 0; i < 24; i++) timeline.note("Spacer");
                var second = timeline.message("Answer", true, null, "Answer", actions::current);
                binding.bind(second, reply, source, null);
                binding.publish();
                actions.reactions.merge(scope, null, actions.reactions.decode(source, "1",
                        Collections.singletonMap("👍", "2"), null));
            });
            onView(withText("Private original")).check(matches(isDisplayed()));
            scenario.onActivity(host -> assertTrue(column.get().getChildAt(0).performLongClick()));
            onView(withText(R.string.message_reply)).inRoot(isPlatformPopup()).perform(click());
            await(scenario, () -> actions.selected() != null && column.get().hasWindowFocus());
            scenario.onActivity(host -> {
                assertEquals(source, actions.selected());
                assertTrue(draft.get().getText().toString().contains("Private original"));
            });
            onView(withText("Private original")).check(matches(isDisplayed()));
            scenario.onActivity(host -> assertTrue(column.get().getChildAt(0).performLongClick()));
            onView(withText("❤️")).inRoot(isPlatformPopup()).check(doesNotExist());
            onView(withText("👍")).inRoot(isPlatformPopup()).perform(click());
            await(scenario, () -> selected.get() != null && column.get().hasWindowFocus());
            assertEquals(source, selected.get());
            scenario.onActivity(host -> scroll.get().scrollTo(0, 100000));
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            scenario.onActivity(host -> {
                var timeline = column.get();
                TextView quote = null, aggregate = null;
                for (int i = 0; i < timeline.getChildCount(); i++) {
                    var item = (TextView) timeline.getChildAt(i);
                    if (item.getText().toString().startsWith("↪")) quote = item;
                    if (item.getText().toString().contains("👍")) aggregate = item;
                }
                assertNotNull(quote);
                assertNotNull(aggregate);
                int position = scroll.get().getScrollY();
                assertTrue(position > 0);
                assertTrue(quote.performClick());
                assertTrue(scroll.get().getScrollY() < position);
                actions.hide(scope, source);
                assertEquals("", quote.getText().toString());
                assertEquals("", aggregate.getText().toString());
                assertEquals("", draft.get().getText().toString());
                assertNull(quote.getParent());
                assertNull(actions.selected());
                actions.close();
                for (int i = 0; i < timeline.getChildCount(); i++) {
                    String text = ((TextView) timeline.getChildAt(i)).getText().toString();
                    assertFalse(text.contains("Private") || text.contains("Answer"));
                }
            });
        }
    }
}
