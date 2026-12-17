package com.nexa.chat.ui;

import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import com.nexa.chat.R;

/** Local initials from the already-disclosed title. Never fetch a profile URL. */
public final class InboxAvatar extends Drawable {
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final String initial;

    public static Drawable forTitle(Context context, String value) {
        String title = value.trim();
        if (title.isEmpty() || !Character.isLetter(title.codePointAt(0)) || title.equals("Direct chat")) {
            var fallback = context.getDrawable(R.drawable.nx_person);
            fallback.setBounds(0, 0, fallback.getIntrinsicWidth(), fallback.getIntrinsicHeight());
            return fallback;
        }
        return new InboxAvatar(context, Character.toUpperCase(title.codePointAt(0)));
    }

    private InboxAvatar(Context context, int code) {
        initial = new String(Character.toChars(code));
        int size = context.getResources().getDimensionPixelSize(R.dimen.nx_24) * 2;
        setBounds(0, 0, size, size);
        fill.setColor(context.getColor(R.color.home_accent_container));
        ink.setColor(context.getColor(R.color.home_accent));
        ink.setTextSize(size * .41f);
        ink.setTextAlign(Paint.Align.CENTER);
        ink.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    }

    @Override public void draw(Canvas canvas) {
        float center = getBounds().width() / 2f;
        canvas.drawCircle(center, center, center, fill);
        canvas.drawText(initial, center, center - (ink.ascent() + ink.descent()) / 2f, ink);
    }
    @Override public void setAlpha(int alpha) { ink.setAlpha(alpha); fill.setAlpha(alpha); invalidateSelf(); }
    @Override public void setColorFilter(ColorFilter filter) { ink.setColorFilter(filter); invalidateSelf(); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
