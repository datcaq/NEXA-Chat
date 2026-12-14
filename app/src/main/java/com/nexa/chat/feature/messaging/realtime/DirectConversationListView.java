package com.nexa.chat.feature.messaging.realtime;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import com.nexa.chat.R;
import com.nexa.chat.feature.messaging.model.Conversation;
import com.nexa.chat.feature.messaging.repository.ConversationRepository;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** Foreground list bound to the same verified scope as the chat launcher. */
public final class DirectConversationListView extends ScrollView implements AutoCloseable {
    private final ConversationRepository repository;
    private final BooleanSupplier current;
    private final Consumer<Conversation> open;
    private final LinearLayout content;
    private final Handler owner = new Handler(Looper.getMainLooper());
    private long generation;
    private boolean closed;

    public DirectConversationListView(Context context, ConversationRepository repository,
            BooleanSupplier current, Consumer<Conversation> open) {
        super(context);
        this.repository = repository;
        this.current = current;
        this.open = open;
        content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        addView(content);
    }

    public void refresh() {
        if (!active()) return;
        long request = ++generation;
        status(R.string.messaging_direct_list_loading, false);
        repository.listConversations().whenComplete((rows, failure) -> owner.post(() -> {
            if (request != generation || !active()) return;
            if (failure != null) status(R.string.messaging_direct_list_error, true);
            else render(rows);
        }));
    }

    private boolean active() {
        return !closed && current.getAsBoolean();
    }

    private void render(List<Conversation> rows) {
        if (rows.isEmpty()) {
            status(R.string.messaging_direct_list_empty, false);
            return;
        }
        content.removeAllViews();
        for (var row : rows) {
            var button = new Button(getContext());
            button.setText(row.getTitle().isEmpty()
                    ? getContext().getString(R.string.messaging_realtime_title) : row.getTitle());
            button.setOnClickListener(ignored -> { if (active()) open.accept(row); });
            content.addView(button);
        }
    }

    private void status(int label, boolean retry) {
        content.removeAllViews();
        var text = new TextView(getContext());
        text.setText(label);
        text.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
        content.addView(text);
        if (retry) {
            var button = new Button(getContext());
            button.setText(R.string.messaging_realtime_retry);
            button.setOnClickListener(ignored -> refresh());
            content.addView(button);
        }
    }

    @Override public void close() {
        closed = true;
        generation++;
        content.removeAllViews();
    }
}
