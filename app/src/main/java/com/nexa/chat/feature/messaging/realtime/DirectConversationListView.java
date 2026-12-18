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
import com.nexa.chat.ui.InboxFormat;
import com.nexa.chat.ui.InboxRow;
import android.widget.EditText;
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

    private EditText search;
    private TextView noMatch;

    public android.view.View withSearch() {
        var layout = new LinearLayout(getContext());
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setBackgroundResource(R.color.home_surface);
        search = (EditText) android.view.LayoutInflater.from(getContext())
                .inflate(R.layout.inbox_search, layout, false);
        InboxRow.adaptSearch(search);
        layout.addView(search);
        noMatch = new TextView(getContext());
        noMatch.setText(R.string.inbox_none);
        noMatch.setGravity(android.view.Gravity.CENTER);
        noMatch.setTextAppearance(R.style.NexaCaption);
        int gap = getResources().getDimensionPixelSize(R.dimen.nx_16);
        noMatch.setPadding(gap, gap, gap, gap);
        noMatch.setCompoundDrawablesWithIntrinsicBounds(0, R.drawable.nx_search, 0, 0);
        noMatch.setCompoundDrawablePadding(gap);
        noMatch.setVisibility(GONE);
        layout.addView(noMatch);
        layout.addView(this, new LinearLayout.LayoutParams(-1, 0, 1));
        search.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) {}
            public void afterTextChanged(android.text.Editable value) { filter(); }
        });
        return layout;
    }

    private void filter() {
        if (search == null || !active()) return;
        String query = InboxFormat.key(search.getText().toString());
        int matches = 0, total = 0;
        for (int i = 0; i < content.getChildCount(); i++) {
            var item = content.getChildAt(i);
            if (!(item.getTag() instanceof String)) continue;
            total++;
            boolean show = ((String) item.getTag()).contains(query);
            if (show) matches++;
            item.setVisibility(show ? VISIBLE : GONE);
        }
        noMatch.setVisibility(total > 0 && matches == 0 ? VISIBLE : GONE);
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
        clearRows();
        if (noMatch != null) noMatch.setVisibility(GONE);
        var clock = java.time.Clock.systemDefaultZone();
        var locale = getResources().getConfiguration().getLocales().get(0);
        for (var row : InboxFormat.sorted(rows)) {
            var button = new InboxRow(getContext());
            String stamp = InboxFormat.timestamp(row.getUpdatedAt(), clock, locale,
                    getContext().getString(R.string.inbox_yesterday));
            button.direct(this::active, row.getTitle().trim().isEmpty()
                    ? getContext().getString(R.string.messaging_realtime_title) : row.getTitle(),
                    stamp, () -> open.accept(row));
            content.addView(button);
        }
        filter();
    }

    private void clearRows() {
        for (int i = 0; i < content.getChildCount(); i++) {
            if (content.getChildAt(i) instanceof InboxRow) ((InboxRow) content.getChildAt(i)).retire();
        }
        content.removeAllViews();
    }

    private void status(int label, boolean retry) {
        clearRows();
        if (noMatch != null) noMatch.setVisibility(GONE);
        if (label == R.string.messaging_direct_list_loading) {
            for (int i = 0; i < 3; i++) content.addView(new com.nexa.chat.ui.InboxSkeleton(getContext()));
        }
        var text = new TextView(getContext());
        text.setText(label);
        text.setTextAppearance(R.style.NexaBody);
        text.setGravity(android.view.Gravity.CENTER);
        int pad = getResources().getDimensionPixelSize(R.dimen.nx_24);
        text.setPadding(pad, pad, pad, pad);
        if (label != R.string.messaging_direct_list_loading) {
            text.setCompoundDrawablesWithIntrinsicBounds(0, retry ? R.drawable.nx_retry : R.drawable.ic_home_messages, 0, 0);
        }
        text.setCompoundDrawableTintList(android.content.res.ColorStateList.valueOf(getContext().getColor(R.color.home_accent)));
        text.setCompoundDrawablePadding(pad / 2);
        text.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
        content.addView(text);
        if (retry) {
            var button = new Button(getContext());
            com.nexa.chat.ui.ChatStyle.action(button, 0, true);
            var retryLayout = new LinearLayout.LayoutParams(-2, -2);
            retryLayout.gravity = android.view.Gravity.CENTER_HORIZONTAL;
            button.setLayoutParams(retryLayout);
            button.setMinWidth(pad * 5);
            button.setText(R.string.messaging_realtime_retry);
            button.setOnClickListener(ignored -> { if (button.getParent() == content) refresh(); });
            content.addView(button);
        }
    }

    @Override public void close() {
        closed = true;
        if (search != null) search.setText("");
        generation++;
        clearRows();
        if (noMatch != null) noMatch.setVisibility(GONE);
    }
}
