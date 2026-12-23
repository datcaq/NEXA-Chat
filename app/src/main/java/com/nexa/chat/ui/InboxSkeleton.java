package com.nexa.chat.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;
import com.nexa.chat.R;

/** Static placeholder, no timeline or animation. */
public final class InboxSkeleton extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float dp;
    public InboxSkeleton(Context context) {
        super(context);
        dp = getResources().getDisplayMetrics().density;
        paint.setColor(context.getColor(R.color.nx_field));
        setMinimumHeight(Math.round(72 * dp));
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }
    @Override protected void onDraw(Canvas canvas) {
        canvas.scale(dp, dp);
        float width = getWidth()/dp;
        canvas.drawCircle(40, 36, 24, paint);
        canvas.drawRoundRect(76, 19, width * .65f, 32, 6, 6, paint);
        canvas.drawRoundRect(76, 41, width - 32, 51, 5, 5, paint);
    }
}
