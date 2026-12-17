package com.nexa.chat.ui;

import android.widget.Button;
import com.nexa.chat.R;

/** Visual treatment only. The host owns enabled state, labels and actions. */
public final class ChatStyle {
    private ChatStyle() {}

    public static void action(Button button, int icon, boolean primary) {
        int gap = button.getResources().getDimensionPixelSize(R.dimen.nx_8);
        button.setAllCaps(false);
        button.setTextSize(15);
        button.setMinHeight(6 * gap);
        button.setMinWidth(6 * gap);
        button.setBackgroundTintList(null);
        button.setBackgroundResource(primary ? R.drawable.nx_cta : R.drawable.nx_row);
        var colors = button.getContext().getColorStateList(
                primary ? R.color.nx_cta_label : R.color.nx_action_label);
        button.setTextColor(colors);
        button.setPadding(gap, gap, gap, gap);
        button.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, 0, 0, 0);
        button.setCompoundDrawableTintList(colors);
        button.setCompoundDrawablePadding(gap);
        // Resolve enabled and disabled colors together, including before first attachment.
        button.refreshDrawableState();
    }
}
