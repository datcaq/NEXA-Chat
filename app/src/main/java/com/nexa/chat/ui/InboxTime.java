package com.nexa.chat.ui;

import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.util.TypedValue;
import com.nexa.chat.R;

/** End slot reserves the wider of the time and badge, independently of title length. */
public final class InboxTime extends Drawable {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final String label, badge;
    private final int secondary, primary, onPrimary;
    private final float unit, height, badgeWidth;

    public InboxTime(Context context, String label) { this(context, label, "", false); }

    InboxTime(Context context, String label, String badge, boolean preview) {
        this.label = label;
        this.badge = badge;
        secondary = context.getColor(R.color.home_secondary);
        primary = context.getColor(R.color.nx_primary);
        onPrimary = context.getColor(R.color.nx_on_primary);
        var dm = context.getResources().getDisplayMetrics();
        unit = dm.density;
        paint.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 12, dm));
        paint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        height = paint.descent() - paint.ascent();
        badgeWidth = badge.isEmpty() ? 0 : Math.max(height + 6 * unit, paint.measureText(badge) + 12 * unit);
        // Align the timestamp with the title even when there is no unread count.
        float secondLine = badge.isEmpty() ? (preview ? height + 4 * unit : 0) : height + 10 * unit;
        setBounds(0, 0, (int)Math.ceil(Math.max(paint.measureText(label), badgeWidth)),
                (int)Math.ceil((label.isEmpty() ? 0 : height) + secondLine));
    }

    @Override public void draw(Canvas canvas) {
        float right = getBounds().width();
        boolean rtl = getLayoutDirection() == android.view.View.LAYOUT_DIRECTION_RTL;
        paint.setColor(secondary);
        paint.setTextAlign(rtl ? Paint.Align.LEFT : Paint.Align.RIGHT);
        canvas.drawText(label, rtl ? 0 : right, -paint.ascent(), paint);
        if (badge.isEmpty()) return;
        float top = label.isEmpty() ? 2 * unit : height + 4 * unit;
        float radius = (height + 6 * unit) / 2;
        paint.setColor(primary);
        float left = rtl ? 0 : right - badgeWidth;
        canvas.drawRoundRect(left, top, left + badgeWidth, top + 2 * radius, radius, radius, paint);
        paint.setColor(onPrimary);
        paint.setTextAlign(Paint.Align.CENTER);
        canvas.drawText(badge, left + badgeWidth / 2, top + 3 * unit - paint.ascent(), paint);
    }
    @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); invalidateSelf(); }
    @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); invalidateSelf(); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
