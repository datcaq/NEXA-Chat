package com.nexa.chat.ui;

import android.content.Context;
import android.content.res.ColorStateList;
import android.widget.Button;
import android.widget.LinearLayout;
import com.nexa.chat.R;
import java.util.function.IntConsumer;

/** Positions follow LocalAttachment.Kind: IMAGE, FILE, VIDEO. */
public final class AttachmentChoices {
    private AttachmentChoices() {}

    public static LinearLayout panel(Context ctx, IntConsumer select) {
        var panel = new LinearLayout(ctx);
        int gap = ctx.getResources().getDimensionPixelSize(R.dimen.nx_8);
        panel.setPadding(gap, gap * 2, gap, gap);
        var screen = ctx.getResources().getConfiguration();
        boolean stacked = screen.screenWidthDp < 360 || screen.fontScale > 1.2f;
        panel.setOrientation(stacked ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        int[] icons = {R.drawable.nx_photo, R.drawable.nx_pdf, R.drawable.nx_video};
        int[] labels = {R.string.inbox_photo, R.string.inbox_pdf, R.string.inbox_video};
        int[] colors = {R.color.home_accent, R.color.nx_error, R.color.nx_success};
        for (int i = 0; i < icons.length; i++) {
            final int index = i;
            var item = new Button(ctx);
            ChatStyle.action(item, 0, false);
            item.setText(labels[i]);
            item.setTextColor(ctx.getColor(R.color.home_text));
            item.setCompoundDrawablesRelativeWithIntrinsicBounds(stacked ? icons[i] : 0,
                    stacked ? 0 : icons[i], 0, 0);
            item.setCompoundDrawableTintList(ColorStateList.valueOf(ctx.getColor(colors[i])));
            item.setOnClickListener(view -> select.accept(index));
            var params = stacked ? new LinearLayout.LayoutParams(-1, -2)
                    : new LinearLayout.LayoutParams(0, -2, 1);
            params.setMargins(gap / 2, gap / 2, gap / 2, gap / 2);
            panel.addView(item, params);
        }
        return panel;
    }
}
