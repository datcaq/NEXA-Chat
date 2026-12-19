package com.nexa.chat.feature.home;

import com.google.android.material.bottomnavigation.BottomNavigationView;
import com.nexa.chat.R;

/** A presentation cap only. Never infer an account total from the visible Inbox. */
final class NavigationUnread {
    private NavigationUnread() {}

    static void show(BottomNavigationView navigation, Long total) {
        int id = R.id.home_tab_messages;
        if (total == null || total <= 0) {
            navigation.removeBadge(id);
            return;
        }
        var context = navigation.getContext();
        var badge = navigation.getOrCreateBadge(id);
        badge.setText(total > 99 ? context.getString(R.string.p1_unread_limit) : Long.toString(total));
        badge.setContentDescriptionForText(context.getString(R.string.p1_unread_accessible, total));
    }
}
