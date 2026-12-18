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
    final TranslationPanel translations = new TranslationPanel(this, new DeviceEngine());
    MessageDecorations decorations;
    private LocalDate lastDay;
    private android.widget.PopupMenu menu;

    private void dismissMenu() {
        if (menu != null) menu.dismiss();
        menu = null;
    }

    @Override protected void onDetachedFromWindow() {
        translations.close();
        dismissMenu();
        if (decorations != null) decorations.close();
        getViewTreeObserver().removeOnScrollChangedListener(scrolled);
        observations.clear();
        super.onDetachedFromWindow();
    }

    private boolean permitted(View anchor, java.util.function.BooleanSupplier allowed) {
        return anchor.getParent() == this && anchor.isAttachedToWindow() && anchor.isShown()
                && hasWindowFocus() && allowed.getAsBoolean();
    }

    private void copyMenu(TextView bubble, String raw, java.util.function.BooleanSupplier allowed) {
        bubble.setOnLongClickListener(anchor -> {
            if (!permitted(anchor, allowed)) return false;
            dismissMenu();
            var popup = new android.widget.PopupMenu(getContext(), anchor);
            popup.getMenu().add(android.R.string.copy);
            var handlers = new java.util.HashMap<Integer, Runnable>();
            if (TranslationEngine.eligible(raw)) {
                popup.getMenu().add(0, R.string.tr_translate, 0, R.string.tr_translate);
                handlers.put(R.string.tr_translate, () -> translations.translate(bubble, raw, allowed));
            }
            if (decorations != null) decorations.menu(bubble, popup.getMenu(), handlers);
            popup.setOnDismissListener(ignored -> {
                anchor.setAlpha(1f);
                if (menu == popup) menu = null;
            });
            popup.setOnMenuItemClickListener(item -> {
                // A focusable popup owns window focus. Recheck the original projection instead.
                if (menu != popup || anchor.getParent() != this || !anchor.isAttachedToWindow()
                        || !anchor.isShown() || !allowed.getAsBoolean()) return true;
                Runnable handler = handlers.get(item.getItemId());
                if (handler != null) {
                    handler.run();
                    return true;
                }
                var clip = android.content.ClipData.newPlainText("", raw);
                var extras = new android.os.PersistableBundle();
                extras.putBoolean("android.content.extra.IS_SENSITIVE", true);
                clip.getDescription().setExtras(extras);
                getContext().getSystemService(android.content.ClipboardManager.class).setPrimaryClip(clip);
                if (android.os.Build.VERSION.SDK_INT < 33) {
                    android.widget.Toast.makeText(getContext(), R.string.inbox_copied,
                            android.widget.Toast.LENGTH_SHORT).show();
                }
                return true;
            });
            menu = popup;
            bubble.setAlpha(.84f);
            popup.show();
            return true;
        });
    }
    public MessageColumn(Context context) {
        super(context);
        setOrientation(VERTICAL);
        setSaveEnabled(false);
        setSaveFromParentEnabled(false);
        setBackgroundResource(R.color.home_background);
    }

    private final java.util.Map<View, Runnable> observations = new java.util.IdentityHashMap<>();

    private final android.view.ViewTreeObserver.OnScrollChangedListener scrolled = () -> {
        if (!observations.isEmpty()) invalidate();
    };

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        translations.attach();
        getViewTreeObserver().addOnScrollChangedListener(scrolled);
    }

    public void observeBubble(View bubble, Runnable observation) {
        if (bubble != null && bubble.getParent() == this) observations.put(bubble, observation);
    }

    private boolean visibleBubble(View bubble) {
        if (!hasWindowFocus() || !bubble.isShown() || bubble.getParent() != this
                || bubble.getWidth() == 0 || bubble.getHeight() == 0) return false;
        for (View v = bubble; v != null; v = v.getParent() instanceof View ? (View) v.getParent() : null)
            if (v.getAlpha() < 1f) return false;
        var bounds = new android.graphics.Rect();
        return bubble.getGlobalVisibleRect(bounds) && bounds.width() == bubble.getWidth()
                && bounds.height() == bubble.getHeight();
    }

    @Override protected void dispatchDraw(android.graphics.Canvas canvas) {
        super.dispatchDraw(canvas);
        if (observations.isEmpty() || !hasWindowFocus()) return;
        for (View bubble : observations.keySet()) {
            if (visibleBubble(bubble)) post(() -> {
                if (!visibleBubble(bubble)) return;
                Runnable observation = observations.remove(bubble);
                if (observation != null) observation.run();
            });
        }
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused && !observations.isEmpty()) invalidate();
        if (focused) post(translations::visible);
    }

    public void reset() {
        translations.reset();
        observations.clear();
        dismissMenu();
        if (decorations != null) decorations.reset();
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
        message(body, mine, timestamp, null, null);
    }

    public TextView message(CharSequence body, boolean mine, Instant timestamp, String raw,
                        java.util.function.BooleanSupplier allowed) {
        if (body == null || body.length() == 0) return null;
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
        text.setTextSize(16);
        text.setBackgroundResource(mine ? R.drawable.nx_out : R.drawable.nx_in);
        text.setTextColor(getContext().getColor(mine ? R.color.nx_on_primary : R.color.home_text));
        text.setPadding(4 * gap, 2 * gap, 4 * gap, 2 * gap);
        text.setLineSpacing(gap / 2f, 1f);
        text.setMaxWidth(Math.round(getResources().getConfiguration().screenWidthDp
                * getResources().getDisplayMetrics().density * .78f));
        text.setText(body);
        if (raw != null && !raw.isEmpty() && allowed != null) {
            copyMenu(text, raw, allowed);
            if (!mine) translations.register(text,raw,allowed);
        }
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
        return text;
    }
    public TextView decorate(TextView bubble, boolean mine, boolean start, boolean end, Runnable member) {
        if (bubble == null) return null;
        float scale = getResources().getDisplayMetrics().density;
        int gap = Math.round(4 * scale);
        int index = indexOfChild(bubble);
        int inset = member == null ? 0 : gap * 12;
        var lp = (LayoutParams) bubble.getLayoutParams();
        lp.topMargin = start ? gap * 2 : gap / 2;
        if (!mine) lp.setMarginStart(inset);
        if (inset > 0) bubble.setMaxWidth(Math.min(bubble.getMaxWidth(),
                Math.round((getResources().getConfiguration().screenWidthDp - 88) * scale)));
        var shape = (android.graphics.drawable.GradientDrawable) bubble.getBackground().mutate();
        float round = 18 * scale, small = 5 * scale;
        float leftTop = !mine && !start ? small : round, rightTop = mine && !start ? small : round;
        float leftBottom = !mine && !end ? small : round, rightBottom = mine && !end ? small : round;
        shape.setCornerRadii(new float[]{leftTop,leftTop,rightTop,rightTop,rightBottom,rightBottom,leftBottom,leftBottom});
        if (inset == 0) return null;
        var time = getChildAt(index + 1);
        if (time != null) time.setPaddingRelative(inset+gap,0,gap,gap);
        if (end) {
            var icon = new android.widget.ImageButton(getContext());
            icon.setContentDescription(getContext().getString(R.string.chat_profile));
            icon.setImageResource(R.drawable.nx_person);
            icon.setBackground(null);
            icon.setPadding(gap*2,gap*2,gap*2,gap*2);
            icon.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
            icon.setOnClickListener(v -> member.run());
            var pos = new LayoutParams(inset,inset);
            pos.topMargin = -inset;
            addView(icon,index+1,pos);
        }
        if (!start) return null;
        var label = new TextView(getContext());
        label.setTextAppearance(R.style.NexaCaption);
        label.setTextColor(getContext().getColor(R.color.home_accent));
        label.setPaddingRelative(inset+gap,gap*2,0,0);
        label.setOnClickListener(v -> member.run());
        addView(label,index,new LayoutParams(-2,-2));
        return label;
    }
}
