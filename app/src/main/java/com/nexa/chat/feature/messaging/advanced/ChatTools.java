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
    void event(String text);
    void mount(LinearLayout parent, EditText input, MessageDecorations decorations, BooleanSupplier ready);
    void row(UUID message, boolean own);
    @Override void close();
}
