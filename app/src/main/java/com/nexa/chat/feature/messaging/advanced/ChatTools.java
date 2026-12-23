package com.nexa.chat.feature.messaging.advanced;

import android.widget.EditText;
import android.widget.LinearLayout;
import com.nexa.chat.ui.MessageDecorations;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

/** Uses the chat's authenticated, already subscribed connection. */
public interface ChatTools extends AutoCloseable {
    MessageActions actions();
    String protocol();
    void subscribed(Predicate<String> send);
    default void subscribed(UUID generation, UUID subscription, Predicate<String> send) {
        subscribed(send);
    }
    default void historyIdentity(UUID message, long sequence) {}
    default boolean acceptsTimelinePage() { return false; }
    void event(String text);
    void mount(LinearLayout parent, EditText input, MessageDecorations decorations, BooleanSupplier ready);
    default void groupScreen(com.nexa.chat.ui.ConversationScreen screen, LinearLayout composer) {}
    default void groupBubble(UUID message, android.widget.TextView bubble, Runnable visible) {
        if (bubble != null && bubble.getParent() instanceof com.nexa.chat.ui.MessageColumn)
            ((com.nexa.chat.ui.MessageColumn) bubble.getParent()).observeBubble(bubble, visible);
    }
    void row(UUID message, boolean own);
    @Override void close();
}
