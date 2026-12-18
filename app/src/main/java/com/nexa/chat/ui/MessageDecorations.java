package com.nexa.chat.ui;

import android.graphics.Rect;
import com.nexa.chat.feature.translation.TranslationSession;
import android.view.Menu;
import android.view.View;
import android.widget.TextView;
import com.nexa.chat.feature.messaging.inbox.DirectReceiptClient.State;
import com.nexa.chat.R;
import com.nexa.chat.feature.messaging.advanced.MessageActions;
import com.nexa.chat.feature.messaging.inbox.DirectReceiptClient;
import java.util.*;

/** Main thread only. Resolve references against this column's current bubbles, not copied wire text. */
public final class MessageDecorations implements AutoCloseable {
    private final MessageColumn column;
    private final MessageActions actions;
    private final DirectReceiptClient receipts;
    private final TextView draft;
    private final Map<UUID, TextView> bubbles = new LinkedHashMap<>();
    private final Map<TextView, UUID> ids = new IdentityHashMap<>();
    private final List<TextView> labels = new ArrayList<>();
    private final List<MessageActions.Row> rows = new ArrayList<>();
    private boolean closed;

    public MessageDecorations(MessageColumn column, MessageActions actions, DirectReceiptClient receipts) {
        this.column = column;
        this.actions = actions;
        this.receipts = receipts != null && receipts.belongsTo(actions.admission()) ? receipts : null;
        if (this.receipts != null) this.receipts.observe(this::render);
        draft = label();
        draft.setVisibility(View.GONE);
        draft.setOnClickListener(v -> actions.select(null));
        column.decorations = this;
        actions.observe(this::render);
    }

    private TranslationSession translations;

    public void translations(TranslationSession.Engine engine) {
        if (closed || translations != null) { engine.close(); return; }
        // MessageActions fences by exact ChatAdmission instance, including visibility and grant/period.
        translations = new TranslationSession(engine, actions::current, actions::contains);
    }

    public TextView draft() { return draft; }

    private TextView label() {
        var text = new TextView(column.getContext());
        text.setTextAppearance(R.style.NexaCaption);
        text.setSaveEnabled(false);
        text.setSaveFromParentEnabled(false);
        int gap = column.getResources().getDimensionPixelSize(R.dimen.nx_4);
        text.setPadding(gap * 2, gap, gap * 2, gap);
        return text;
    }

    public void bind(TextView bubble, UUID id, UUID replyToMessageId, UUID clientMessageId) {
        if (closed || bubble == null || !actions.current()) return;
        rows.add(actions.row(id, replyToMessageId, clientMessageId));
        ids.put(bubble, id);
        bubbles.put(id, bubble);
    }

    public void publish() {
        if (!closed) actions.replaceVisible(rows);
    }

    public boolean interceptReply(String body, Runnable accepted) {
        if (closed || actions.selected() == null && actions.pending() == null) return false;
        if (actions.submit(body)) accepted.run();
        return true;
    }

    void menu(TextView bubble, Menu menu, Map<Integer, Runnable> handlers) {
        UUID id = ids.get(bubble);
        if (closed || id == null || !actions.contains(id)) return;
        if (actions.canReply(id)) {
            menu.add(0, 1, 1, R.string.message_reply);
            handlers.put(1, () -> actions.select(id));
        }
        if (translations != null) {
            menu.add(0, 100, 100, R.string.v4_translate_vi);
            menu.add(0, 101, 101, R.string.v4_translate_en);
            handlers.put(100, () -> translate(id,bubble,TranslationSession.Direction.EN_TO_VI));
            handlers.put(101, () -> translate(id,bubble,TranslationSession.Direction.VI_TO_EN));
        }
        int index = 2;
        for (String emoji : actions.reactions.choices(id)) {
            menu.add(0, index, index, emoji);
            handlers.put(index++, () -> actions.reactions.toggle(id, emoji));
        }
    }

    private void translate(UUID id, TextView bubble, TranslationSession.Direction direction) {
        if (closed || bubbles.get(id) != bubble || !bubble.isShown() || !actions.contains(id)) return;
        translations.request(id,bubble.getText().toString(),direction,success -> {
            if (closed || bubbles.get(id) != bubble || !actions.contains(id)) return;
            render();
            if (!success && bubble.isShown()) android.widget.Toast.makeText(column.getContext(),
                    R.string.v4_translation_failed,android.widget.Toast.LENGTH_SHORT).show();
        });
        render();
    }

    private String preview(UUID id) {
        TextView original = bubbles.get(id);
        if (original == null || !actions.contains(id)) return "";
        String raw = original.getText().toString();
        return raw.substring(0, raw.offsetByCodePoints(0, Math.min(100, raw.codePointCount(0, raw.length()))));
    }

    private void jump(UUID id) {
        TextView target = bubbles.get(id);
        if (closed || target == null || !actions.contains(id) || target.getParent() != column
                || !target.isShown() || !column.hasWindowFocus()) return;
        target.requestRectangleOnScreen(new Rect(0, 0, target.getWidth(), target.getHeight()), true);
        target.sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent.TYPE_VIEW_FOCUSED);
    }

    private void clearLabels() {
        draft.setText("");
        draft.setVisibility(View.GONE);
        for (var label : labels) {
            label.setText("");
            label.setOnClickListener(null);
            column.removeView(label);
        }
        labels.clear();
    }

    private final Map<UUID, State> evidence = new HashMap<>();

    public void receipt(UUID id, State state) {
        if (closed || !actions.contains(id) || !bubbles.containsKey(id)) return;
        evidence.put(id, Objects.requireNonNull(state));
        render();
    }

    public void render() {
        if (closed) return;
        clearLabels();
        if (!actions.current()) { close(); return; }
        UUID selected = actions.selected();
        if (selected != null) {
            draft.setText(column.getContext().getString(R.string.message_quoting, preview(selected)));
            draft.setVisibility(View.VISIBLE);
        } else if (actions.pending() != null) {
            draft.setText(R.string.messaging_realtime_pending);
            draft.setVisibility(View.VISIBLE);
        }
        for (var entry : bubbles.entrySet()) {
            UUID id = entry.getKey();
            var bubble = entry.getValue();
            if (!actions.contains(id)) {
                if (translations != null) translations.remove(id);
                scrub(bubble);
                continue;
            }
            UUID target = actions.target(id);
            if (target != null && bubbles.containsKey(target)) {
                var quote = label();
                quote.setText("↪ " + preview(target));
                quote.setOnClickListener(v -> {
                    if (target.equals(actions.target(id))) jump(target);
                });
                labels.add(quote);
                column.addView(quote, column.indexOfChild(bubble));
            }
            if (translations != null) {
                String translated = translations.result(id,bubble.getText().toString());
                if (translated != null) {
                    var translation = label();
                    translation.setText(column.getContext().getString(R.string.v4_translation,translated));
                    labels.add(translation);
                    column.addView(translation,column.indexOfChild(bubble) + 1);
                }
            }
            var summary = new StringBuilder();
            var reactions = actions.reactions.get(id);
            if (reactions != null) reactions.counts.forEach((emoji, count) ->
                    summary.append(emoji).append(' ').append(count).append("  "));
            if (evidence.containsKey(id)) {
                State state = evidence.get(id);
                if (state != State.UNKNOWN) summary.append(column.getContext().getString(
                        state == State.SEEN ? R.string.messaging_receipt_read : R.string.messaging_receipt_delivered));
            } else if (receipts != null && Boolean.TRUE.equals(receipts.seen(id)))
                summary.append(column.getContext().getString(R.string.messaging_receipt_read));
            else if (receipts != null && receipts.deliveredAt(id) != null)
                summary.append(column.getContext().getString(R.string.messaging_receipt_delivered));
            if (summary.length() > 0) {
                var trailing = label();
                trailing.setText(summary);
                labels.add(trailing);
                column.addView(trailing, column.indexOfChild(bubble) + 1);
            }
        }
    }

    private void scrub(TextView bubble) {
        bubble.setText("");
        bubble.setOnLongClickListener(null);
        bubble.setVisibility(View.GONE);
    }

    void reset() {
        if (translations != null) translations.clear();
        clearLabels();
        for (var bubble : bubbles.values()) scrub(bubble);
        evidence.clear();
        rows.clear();
        bubbles.clear();
        ids.clear();
    }

    @Override public void close() {
        if (closed) return;
        closed = true;
        column.decorations = null;
        draft.setOnClickListener(null);
        reset();
        if (translations != null) translations.close();
        actions.close();
        if (receipts != null) receipts.close();
    }
}
