package com.nexa.chat.feature.messaging.inbox;
import static org.junit.Assert.*;
import org.junit.Test;

public class MapTargetTest {
    @Test public void cachedFixCanBeReplacedButConsentExpires() {
        long now = 120_000_000_000L;
        assertFalse(MapTarget.fresh(now, 0, false));
        assertFalse(MapTarget.fresh(now, now+1, false));
        assertFalse(MapTarget.fresh(now, now, true));
        assertFalse(MapTarget.fresh(now, now-60_000_000_001L, false));
        assertTrue(MapTarget.fresh(now, now-60_000_000_000L, false));
        assertTrue(MapTarget.fresh(now, now, false));
        assertFalse(MapTarget.fresh(now+60_000_000_001L, now, false));
    }
    @Test public void linkUsesLatitudeFirstAndEscapedSeparator() {
        MapTarget link = new MapTarget(-12.75, 0.000001);
        assertEquals("-12.75,0.000001", link.point);
        assertEquals("https://www.google.com/maps/search/?api=1&query=-12.75%2C0.000001", link.web);
    }
    @Test public void invalidCoordinatesCannotLeaveApp() {
        for (double v : new double[]{Double.NaN, Double.POSITIVE_INFINITY, -181, 181}) {
            assertThrows(IllegalArgumentException.class, () -> new MapTarget(0,v));
            assertThrows(IllegalArgumentException.class, () -> new MapTarget(v,0));
        }
        assertThrows(IllegalArgumentException.class, () -> new MapTarget(-90.001,0));
        assertEquals("90.0,-180.0", new MapTarget(90,-180).point);
    }
}
