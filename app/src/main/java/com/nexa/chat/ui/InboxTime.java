package com.nexa.chat.ui;

import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.util.TypedValue;
import com.nexa.chat.R;

/** End slot independent of title length. The row exposes the time to accessibility. */
public final class InboxTime extends Drawable {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final String label;

    public InboxTime(Context context, String label) {
        this.label = label;
        paint.setColor(context.getColor(R.color.home_secondary));
        paint.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 12,
                context.getResources().getDisplayMetrics()));
        setBounds(0, 0, (int) Math.ceil(paint.measureText(label)),
                (int) Math.ceil(paint.descent() - paint.ascent()));
    }

    @Override public void draw(Canvas canvas) {
        canvas.drawText(label, 0, -paint.ascent(), paint);
    }
    @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); invalidateSelf(); }
    @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); invalidateSelf(); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
