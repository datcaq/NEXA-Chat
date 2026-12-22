package com.nexa.chat.feature.messaging.inbox;
import static org.junit.Assert.*;
import org.junit.Test;

public class MapTargetTest {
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
