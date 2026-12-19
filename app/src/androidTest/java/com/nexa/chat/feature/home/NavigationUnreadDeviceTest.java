package com.nexa.chat.feature.home;

import static org.junit.Assert.*;
import androidx.test.core.app.ActivityScenario;
import com.google.android.material.bottomnavigation.BottomNavigationView;
import com.nexa.chat.MainActivity;
import com.nexa.chat.R;
import org.junit.Test;

public class NavigationUnreadDeviceTest {
    @Test public void authoritativeLongIsCappedOnlyForSightAndClearedOnUnknown() {
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(activity -> {
                var nav = new BottomNavigationView(activity);
                nav.inflateMenu(R.menu.home_navigation);
                int id = R.id.home_tab_messages;
                for (Long count : new Long[]{null, 0L, 1L, 99L, 100L, Long.MAX_VALUE, null, 7L, 0L}) {
                    NavigationUnread.show(nav, count);
                    var badge = nav.getBadge(id);
                    if (count == null || count == 0) {
                        assertNull(badge);
                    } else {
                        assertNotNull(badge);
                        assertEquals(count > 99 ? "99+" : count.toString(), badge.getText());
                        assertEquals(activity.getString(R.string.p1_unread_accessible, count),
                                badge.getContentDescription().toString());
                    }
                    assertNull(nav.getBadge(R.id.home_tab_menu));
                }
            });
        }
    }
}
