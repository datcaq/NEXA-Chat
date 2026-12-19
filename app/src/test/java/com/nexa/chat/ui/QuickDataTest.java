package com.nexa.chat.ui;

import java.util.UUID;
import org.junit.Test;
import static org.junit.Assert.*;

public class QuickDataTest {
    @Test public void acceptsInternationalTelephoneOnly() {
        assertEquals("+12025550102", QuickData.phone("tel:+12025550102"));
        assertEquals("+84912345678", QuickData.phone("+84912345678"));
    }

    @Test public void neverFollowsLinksOrDialInstructions() {
        for (String s : new String[]{null, "", "tel:123", "tel:+12025550102;ext=1",
                "https://example.org/", "intent:tel:+12025550102", "+12025550102#",
                "+12025550102"+"0".repeat(20)}) assertNull(QuickData.phone(s));
    }

    @Test public void mainAndWorkPartitionButOtherFiltersSpanBoth() {
        for (boolean marked : new boolean[]{true, false}) {
            assertEquals(!marked, QuickData.include(true,false,marked));
            assertEquals(marked, QuickData.include(true,true,marked));
            assertTrue(QuickData.include(false,false,marked));
        }
    }

    @Test public void temporaryWorkIsPrivateToAccountThreadAndAuthority() {
        UUID a = UUID.randomUUID(), b = UUID.randomUUID(), thread = UUID.randomUUID();
        UUID authority = UUID.randomUUID();
        String key = QuickData.workKey(a, thread, authority);
        assertNotEquals(key, QuickData.workKey(a, thread, UUID.randomUUID()));
        assertEquals(key, QuickData.workKey(a, thread, authority));
        assertNotEquals(key, QuickData.workKey(b, thread, authority));
        assertNotEquals(key, QuickData.workKey(a, UUID.randomUUID(), authority));
    }
}
