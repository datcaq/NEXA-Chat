package com.nexa.chat.ui;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.text.SpannableStringBuilder;
import android.text.TextUtils;
import android.text.style.*;
import android.view.Gravity;
import android.widget.Button;
import com.nexa.chat.R;
import java.util.function.BooleanSupplier;

/** One accessible action per row. No repository, cached projection, saved text or remote image loading. */
public final class InboxRow extends Button {
    public static void adaptSearch(android.widget.EditText field) {
        var cfg = field.getResources().getConfiguration();
        if (cfg.fontScale > 1.3f || (cfg.screenWidthDp <= 360 && cfg.fontScale > 1.1f)) {
            field.setHint(R.string.inbox_short_hint);
            field.setContentDescription(field.getContext().getString(R.string.inbox_search));
        }
    }

    public InboxRow(Context context) {
        super(context);
        setSaveEnabled(false);
        setAllCaps(false);
        setBackgroundTintList(null);
        setBackgroundResource(R.drawable.nx_inbox_row);
        setTextColor(context.getColor(R.color.home_text));
        setTextSize(16);
        setTypeface(Typeface.DEFAULT);
        setLetterSpacing(0);
        setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        setEllipsize(TextUtils.TruncateAt.END);
        int gap = getResources().getDimensionPixelSize(R.dimen.nx_4);
        setPadding(4 * gap, 3 * gap, 4 * gap, 3 * gap);
        setCompoundDrawablePadding(3 * gap);
        setMinHeight(18 * gap);
        setLineSpacing(gap * .5f, 1f);
    }

    /** Current DIRECT contract has no authorized preview, unread evidence or peer avatar. */
    public void direct(BooleanSupplier current, String title, String time, Runnable open) {
        bind(current, title, time, null, null, null, 0, open);
    }

    // Already-redacted presentation values only. Optional slots exercised by androidTest.
    void bind(BooleanSupplier current, String title, String time, String line, Integer count,
              Drawable avatar, int icon, Runnable open) {
        if (!current.getAsBoolean()) return;
        retire();
        if (title == null || title.trim().isEmpty()) return;
        Context c = getContext();
        boolean preview = line != null && !line.isEmpty();
        String badge = InboxLabels.badge(count);
        boolean unread = !badge.isEmpty();
        String stamp = time == null ? "" : time;
        var text = new SpannableStringBuilder(title);
        text.setSpan(unread ? new StyleSpan(Typeface.BOLD) : new TypefaceSpan("sans-serif-medium"),
                0, text.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        var cfg = getResources().getConfiguration();
        boolean compact = cfg.fontScale >= 1.5f || (cfg.screenWidthDp <= 360 && cfg.fontScale > 1.1f);
        if (preview) {
            text.append('\n');
            if (icon != 0) {
                Drawable glyph = c.getDrawable(icon).mutate();
                glyph.setTint(c.getColor(unread ? R.color.home_accent : R.color.home_secondary));
                int size = Math.round(getTextSize());
                glyph.setBounds(0, 0, size, size);
                text.append("  ");
                text.setSpan(new ImageSpan(glyph, ImageSpan.ALIGN_BASELINE), text.length()-2, text.length()-1, 33);
            }
            int start = text.length();
            text.append(line);
            text.setSpan(new RelativeSizeSpan(.88f), start, text.length(), 33);
            text.setSpan(new ForegroundColorSpan(c.getColor(unread ? R.color.home_text : R.color.home_secondary)), start, text.length(), 33);
            if (unread) text.setSpan(new TypefaceSpan("sans-serif-medium"), start, text.length(), 33);
        }
        if (compact && !stamp.isEmpty()) {
            text.append('\n').append(stamp);
            int start = text.length() - stamp.length();
            text.setSpan(new RelativeSizeSpan(.78f), start, text.length(), 33);
            text.setSpan(new ForegroundColorSpan(c.getColor(R.color.home_secondary)), start, text.length(), 33);
        }
        setMaxLines(compact ? (preview ? 9 : 6) : preview ? 3 : 2);
        var trailing = new InboxTime(c, compact ? "" : stamp, badge, preview);
        setCompoundDrawablesRelative(avatar == null ? InboxAvatar.forTitle(c, title) : avatar, null,
                trailing.getBounds().isEmpty() ? null : trailing, null);
        setContentDescription(title + (preview ? ", " + line : "") + (stamp.isEmpty() ? "" : ", " + stamp)
                + (unread ? ", " + c.getString(R.string.inbox_unread_number, count) : ""));
        setText(text);
        setTag(InboxFormat.key(title));
        setOnClickListener(v -> {
            if (!current.getAsBoolean()) retire();
            else if (getParent() != null && getVisibility() == VISIBLE) open.run();
        });
        setVisibility(VISIBLE);
    }

    public void retire() {
        setVisibility(GONE);
        setOnClickListener(null);
        setOnLongClickListener(null);
        setLongClickable(false);
        setTag(null);
        setText("");
        setContentDescription(null);
        setCompoundDrawablesRelative(null, null, null, null);
    }
}
