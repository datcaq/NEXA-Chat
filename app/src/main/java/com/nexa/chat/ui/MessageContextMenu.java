package com.nexa.chat.ui;

import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewTreeObserver;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.ScrollView;
import android.widget.TextView;

import com.nexa.chat.R;
import java.util.List;
import java.util.function.BooleanSupplier;

/** A transient menu over the live message. Never duplicate text, media or the conversation hierarchy. */
final class MessageContextMenu extends FrameLayout {
    private final TextView anchor;
    private final List<View> cards;
    private final PopupWindow window;
    private final LinearLayout choices, rows;
    private final HorizontalScrollView reactions;
    private final ScrollView actions;
    private final Path spotlight = new Path();
    private final Rect message = new Rect();
    private final int[] origin = new int[2];
    private final ViewTreeObserver.OnGlobalLayoutListener reposition = this::requestLayout;
    private BooleanSupplier permitted;
    private boolean consumed;

    MessageContextMenu(TextView bubble, List<View> parts) {
        super(bubble.getContext());
        anchor = bubble;
        cards = parts;
        setWillNotDraw(false);
        setSaveFromParentEnabled(false);
        setOnClickListener(v -> dismiss());
        window = new PopupWindow(this, LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, true);
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.setInputMethodMode(PopupWindow.INPUT_METHOD_NEEDED);
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        window.setAnimationStyle(R.style.NexaMessageMenuAnimation);

        choices = new LinearLayout(getContext());
        // Keep the contract glyphs in the same visual order in RTL conversations.
        choices.setLayoutDirection(LAYOUT_DIRECTION_LTR);
        reactions = new HorizontalScrollView(getContext());
        reactions.setHorizontalScrollBarEnabled(false);
        reactions.addView(choices);
        surface(reactions, 32);
        rows = new LinearLayout(getContext());
        rows.setOrientation(LinearLayout.VERTICAL);
        actions = new ScrollView(getContext());
        actions.addView(rows, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        surface(actions, 18);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private GradientDrawable shape(int color, int radius) {
        var drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radius));
        return drawable;
    }

    private void surface(FrameLayout panel, int radius) {
        panel.setBackground(shape(getContext().getColor(R.color.home_surface), radius));
        panel.setClipToOutline(true);
        panel.setElevation(dp(7));
        panel.setPadding(dp(5), dp(5), dp(5), dp(5));
        panel.setVisibility(GONE);
        addView(panel);
    }

    private void bind(TextView label, Runnable callback, boolean selected) {
        label.setFocusable(true);
        label.setSaveEnabled(false);
        label.setSelected(selected);
        int accent = getContext().getColor(R.color.home_accent);
        var background = shape(selected ? getContext().getColor(R.color.home_accent_container)
                : Color.TRANSPARENT, 24);
        if (selected) background.setStroke(dp(1), accent);
        label.setBackground(new RippleDrawable(ColorStateList.valueOf((accent & 0xffffff) | 0x30000000),
                background, shape(Color.WHITE, 24)));
        label.setOnClickListener(v -> {
            if (consumed || !window.isShowing()) return;
            consumed = true;
            try {
                if (permitted.getAsBoolean()) callback.run();
            } finally {
                dismiss();
            }
        });
    }

    void reaction(String glyph, boolean selected, Runnable callback) {
        var label = new TextView(getContext()) {
            @Override public void setPressed(boolean pressed) {
                super.setPressed(pressed);
                float scale = pressed ? .88f : 1f;
                animate().scaleX(scale).scaleY(scale).setDuration(120).start();
            }
        };
        label.setText(glyph);
        label.setGravity(Gravity.CENTER);
        label.setIncludeFontPadding(false);
        label.setSingleLine();
        label.setTextSize(TypedValue.COMPLEX_UNIT_PX, Math.min(dp(36),
                TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 28, getResources().getDisplayMetrics())));
        bind(label, callback, selected);
        // Order only the choices supplied by the current projection. Never create additional reactions.
        int order = "❤️😆😮😢😡👍".indexOf(glyph);
        int position = 0;
        while (position < choices.getChildCount()
                && (int) choices.getChildAt(position).getTag() < order) position++;
        label.setTag(order);
        choices.addView(label, position, new LinearLayout.LayoutParams(dp(48), dp(48)));
        reactions.setVisibility(VISIBLE);
    }

    void action(int title, int icon, Runnable callback) {
        if (rows.getChildCount() > 0) {
            var divider = new View(getContext());
            divider.setBackgroundResource(R.color.nx_divider);
            var line = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 1);
            line.setMarginStart(dp(46));
            line.setMarginEnd(dp(10));
            rows.addView(divider, line);
        }
        var label = new TextView(getContext());
        label.setTextAppearance(R.style.NexaBody);
        label.setTextSize(15);
        label.setTextColor(getContext().getColor(R.color.home_text));
        label.setText(title);
        label.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        label.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, 0, 0, 0);
        label.setCompoundDrawablePadding(dp(13));
        label.setPaddingRelative(dp(12), dp(6), dp(12), dp(6));
        label.setMinHeight(dp(48));
        bind(label, callback, false);
        rows.addView(label, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        actions.setVisibility(VISIBLE);
    }

    boolean owns(View bubble) { return anchor == bubble; }
    boolean isEmpty() { return choices.getChildCount() + rows.getChildCount() == 0; }
    void dismiss() { window.dismiss(); }

    void show(BooleanSupplier allowed, Runnable closed) {
        permitted = allowed;
        window.setOnDismissListener(() -> {
            anchor.getViewTreeObserver().removeOnGlobalLayoutListener(reposition);
            closed.run();
        });
        window.showAtLocation(anchor, Gravity.NO_GRAVITY, 0, 0);
        anchor.getViewTreeObserver().addOnGlobalLayoutListener(reposition);
    }

    private void include(View view) {
        var rect = new Rect();
        if (!view.isShown() || !view.getLocalVisibleRect(rect)) return;
        int[] screen = new int[2];
        view.getLocationOnScreen(screen);
        rect.offset(screen[0] - origin[0], screen[1] - origin[1]);
        message.union(rect);
        spotlight.addRoundRect(rect.left, rect.top, rect.right, rect.bottom,
                dp(14), dp(14), Path.Direction.CW);
    }

    @Override protected void onDraw(Canvas canvas) {
        int save = canvas.save();
        canvas.clipOutPath(spotlight);
        canvas.drawColor(0x570D1220);
        canvas.restoreToCount(save);
    }

    private int measurePanel(View panel, int width, int limit) {
        if (panel.getVisibility() != VISIBLE) return 0;
        panel.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(Math.max(0, limit), MeasureSpec.AT_MOST));
        return panel.getMeasuredHeight();
    }

    private void place(View panel, int y, Rect safe) {
        if (panel.getVisibility() != VISIBLE) return;
        int width = panel.getMeasuredWidth();
        int x = message.centerX() > safe.centerX() ? message.right - width : message.left;
        x = Math.max(safe.left, Math.min(x, safe.right - width));
        panel.layout(x, y, x + width, y + panel.getMeasuredHeight());
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        getLocationOnScreen(origin);
        var safe = new Rect();
        anchor.getWindowVisibleDisplayFrame(safe);
        safe.offset(-origin[0], -origin[1]);
        spotlight.rewind();
        message.setEmpty();
        include(anchor);
        if (cards != null) for (View card : cards) include(card);
        if (!safe.intersect(0, 0, getWidth(), getHeight()) || !message.intersect(safe)) {
            post(this::dismiss);
            return;
        }

        int gap = dp(8);
        int barWidth = choices.getChildCount() * dp(48) + dp(5) * 2;
        safe.inset(Math.min(dp(10), Math.max(0, (safe.width() - barWidth) / 2)), gap);
        int bar = measurePanel(reactions, Math.min(safe.width(), barWidth), safe.height());
        int width = Math.min(safe.width(), dp(216));
        int separation = bar == 0 ? 0 : gap;
        int list = measurePanel(actions, width, safe.height() - bar - separation);
        int above = message.top - safe.top - gap;
        int below = safe.bottom - message.bottom - gap;
        int barY = message.top - gap - bar;
        int listY = message.bottom + gap;
        if (above < bar && below >= bar + separation + list) {
            barY = listY;
            listY += bar + separation;
        } else if (below < list && above >= bar + separation + list) {
            listY = message.top - gap - list;
            barY = listY - separation - bar;
        } else if (above < bar || below < list) {
            // A tall attachment, keyboard or landscape can leave only part of the viewport.
            // Keep the selected content visible between the panels and scroll actions if necessary.
            barY = Math.max(safe.top, Math.min(barY, safe.bottom - bar - separation - list));
            listY = Math.max(barY + bar + separation, Math.min(listY, safe.bottom - list));
        }
        place(reactions, barY, safe);
        place(actions, listY, safe);
        invalidate();
    }
}
