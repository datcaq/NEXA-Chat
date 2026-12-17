package com.nexa.chat.ui;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.nexa.chat.R;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;

/** Only renders owner projections. Never retain a timeline in Android saved state. */
public final class MessageColumn extends LinearLayout {
    private LocalDate lastDay;
    public MessageColumn(Context context) {
        super(context);
        setOrientation(VERTICAL);
        setSaveEnabled(false);
        setSaveFromParentEnabled(false);
        setBackgroundResource(R.color.home_background);
    }

    public void reset() {
        removeAllViews();
        lastDay = null;
    }

    public void setText(int status) {
        reset();
        note(getContext().getString(status));
    }

    public void note(CharSequence value) {
        if (value.length() == 0) return;
        TextView text = new TextView(getContext());
        text.setTextAppearance(R.style.NexaCaption);
        text.setGravity(Gravity.CENTER);
        text.setText(value);
        int gap = getResources().getDimensionPixelSize(R.dimen.nx_8);
        text.setPadding(0, gap, 0, gap);
        addView(text, new LayoutParams(-1, -2));
    }

    public void message(CharSequence body, boolean mine, Instant timestamp) {
        if (body == null || body.length() == 0) return;
        var locale = getResources().getConfiguration().getLocales().get(0);
        java.time.ZonedDateTime local = null;
        if (timestamp != null) {
            try { local = timestamp.atZone(ZoneId.systemDefault()); }
            catch (java.time.DateTimeException unsupported) { /* Leave unsupported times out. */ }
        }
        if (local != null && !local.toLocalDate().equals(lastDay)) {
            lastDay = local.toLocalDate();
            note(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale).format(lastDay));
        }
        int gap = getResources().getDimensionPixelSize(R.dimen.nx_4);
        TextView text = new TextView(getContext());
        text.setTextAppearance(R.style.NexaBody);
        text.setBackgroundResource(mine ? R.drawable.nx_out : R.drawable.nx_in);
        text.setTextColor(getContext().getColor(mine ? R.color.nx_on_primary : R.color.home_text));
        text.setPadding(4 * gap, 2 * gap, 4 * gap, 2 * gap);
        text.setLineSpacing(gap / 2f, 1f);
        text.setMaxWidth(Math.round(getResources().getConfiguration().screenWidthDp
                * getResources().getDisplayMetrics().density * .78f));
        text.setText(body);
        text.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
        LayoutParams row = new LayoutParams(-2, -2);
        row.gravity = mine ? Gravity.END : Gravity.START;
        row.setMarginStart(mine ? 6 * gap : 0);
        row.setMarginEnd(mine ? 0 : 6 * gap);
        row.topMargin = gap;
        row.bottomMargin = gap / 2;
        addView(text, row);
        if (local != null) {
            TextView time = new TextView(getContext());
            time.setTextAppearance(R.style.NexaTime);
            time.setPadding(gap, 0, gap, gap);
            time.setGravity(row.gravity);
            time.setText(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale).format(local));
            addView(time, new LayoutParams(-1, -2));
        }
    }
}
