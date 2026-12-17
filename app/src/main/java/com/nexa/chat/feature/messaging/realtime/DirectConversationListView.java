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
            button.setAllCaps(false);
            button.setBackgroundResource(R.drawable.nx_tile);
            button.setTextColor(getContext().getColor(R.color.home_text));
            int gap = getResources().getDimensionPixelSize(R.dimen.nx_12);
            button.setPadding(gap, gap, gap, gap);
            button.setMinHeight(gap * 5);
            button.setGravity(android.view.Gravity.START | android.view.Gravity.CENTER_VERTICAL);
            button.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_home_profile, 0, 0, 0);
            button.setCompoundDrawableTintList(android.content.res.ColorStateList.valueOf(getContext().getColor(R.color.home_accent)));
            button.setCompoundDrawablePadding(gap);
            var params = new android.widget.LinearLayout.LayoutParams(-1, -2);
            params.setMargins(gap, gap / 2, gap, gap / 2);
            button.setLayoutParams(params);
            button.setText(row.getTitle().isEmpty()
                    ? getContext().getString(R.string.messaging_realtime_title) : row.getTitle());
            if (row.getUpdatedAt() != null) {
                try {
                    var local = java.time.Instant.parse(row.getUpdatedAt()).atZone(java.time.ZoneId.systemDefault());
                    var format = java.time.format.DateTimeFormatter.ofLocalizedDateTime(
                            java.time.format.FormatStyle.SHORT).withLocale(getResources().getConfiguration().getLocales().get(0));
                    var label = new android.text.SpannableStringBuilder(button.getText());
                    label.append("\n");
                    int start = label.length();
                    label.append(format.format(local));
                    label.setSpan(new android.text.style.RelativeSizeSpan(0.82f), start, label.length(), 0);
                    label.setSpan(new android.text.style.ForegroundColorSpan(getContext().getColor(R.color.home_secondary)),
                            start, label.length(), 0);
                    button.setText(label);
                } catch (java.time.DateTimeException invalid) { /* No displayable timestamp. */ }
            }
            button.setOnClickListener(ignored -> { if (active()) open.accept(row); });
            content.addView(button);
        }
    }

    private void status(int label, boolean retry) {
        content.removeAllViews();
        var text = new TextView(getContext());
        text.setText(label);
        text.setTextAppearance(R.style.NexaBody);
        text.setGravity(android.view.Gravity.CENTER);
        int pad = getResources().getDimensionPixelSize(R.dimen.nx_24);
        text.setPadding(pad, pad * 2, pad, pad);
        text.setCompoundDrawablesWithIntrinsicBounds(0, R.drawable.ic_home_messages, 0, 0);
        text.setCompoundDrawableTintList(android.content.res.ColorStateList.valueOf(getContext().getColor(R.color.home_accent)));
        text.setCompoundDrawablePadding(pad / 2);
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
